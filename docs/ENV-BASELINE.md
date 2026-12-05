# 环境基线（本机 WSL2 + VPS）— 动手前只读巡检结果

**日期**: 2026-12-04　**方法**: VPS 经只读 SSH（`sudo -n` 仅用于读配置/日志，未改任何东西；日志只输出脱敏后的路径/状态码统计）；本机由 `f1-local-env` 只读调查 + 主线核对。
**用途**: M0 及后续所有操作的边界。★ = 主线亲自核对。

## 1. 完整链路（四跳）

```
手机/App
  │ HTTPS(H2)  Cookie: dg_token=…
  ▼
[VPS] nginx/1.24.0 (宿主) :443  /etc/nginx/sites-available/<your-gateway-host> ★
  │   proxy_pass http://127.0.0.1:18088；Host=$host；X-Forwarded-Proto=$scheme；Upgrade/Connection "upgrade"
  │   proxy_read/send_timeout 3600s；**无 client_max_body_size（默认 1 MB）**；无 HSTS/CSP
  │   TLS：Let's Encrypt（certbot.timer 在跑，剩 45 天）；options-ssl-nginx.conf = **仅 TLSv1.2**；H2 由同端口其他 vhost 的 listen http2 带动
  ▼
[VPS] dsh-edge（Docker nginx:1.27-alpine，network=host，restart=unless-stopped，Up 6 周）127.0.0.1:18088 ★
  │   配置只读挂载 /opt/dsh-edge/nginx.conf（副本 ~/dsh-edge-nginx.conf、~/dsh-edge-compose.yml）
  │   proxy_pass http://127.0.0.1:3088；X-Forwarded-Proto https（硬编码→网关 Cookie 带 Secure）
  │   client_max_body_size 128m；map $http_upgrade $connection_upgrade；proxy_buffering off；proxy_request_buffering off；3600s
  ▼
[VPS] sshd 127.0.0.1:3088（反向隧道；GatewayPorts=no→仅回环；ufw 未放行 3088）★
  │   ssh -N -T -o ExitOnForwardFailure=yes -i ~/.ssh/id_ed25519 -R 3088:127.0.0.1:3088 ubuntu@<VPS>（ServerAliveInterval=15，退出 3 s 重拨）
  ▼
[本机 WSL2] gateway.mjs 127.0.0.1:3088
  │   GET /?t= → 302 + Set-Cookie dg_token（HttpOnly, SameSite=Lax, 1 年, Secure）；无 Cookie → 401；错 ?t= 全局 30 次/分限流
  │   自持 dsh-auth-*（.dsh-web-token 由 start.mjs 从 dsh stdout 抓取）；Host/Origin 重写 127.0.0.1:3080；WS 裸 TCP 管道
  │   HTML 注入 manifest + SW；/plugins/ 内联大图 → /dg-asset/；/api 的 401 原样回客户端
  ▼
[本机] dsh web 127.0.0.1:3080（node bin.js web --no-open；profile web；DSH 0.2.2-rc.5）
```

## 2. VPS（<VPS-IP>，VM-0-16-ubuntu）

| 项 | 值 |
|---|---|
| 系统/资源 | Ubuntu 24.04，2 vCPU，1.9 GiB（可用 ~0.9 GiB），50 GB（余 18 GB），uptime 189 天；同机跑 BT-Panel、docker、mariadb、wordpress、xianyu 等十余个服务 |
| 公网监听 | 22, 80, 443（nginx）, 37761（BT-Panel）, 8088（inventory）, 3306（mariadb，eth0 入站被 iptables DROP）, 20/21 等；ufw default deny incoming |
| 回环监听 | **3088 sshd（隧道）**、18088 nginx（=dsh-edge，host 网络）、8000/8820/8821/9000/5001/6380 docker-proxy、53 |
| sshd | `AllowTcpForwarding yes`、`GatewayPorts no`、`PasswordAuthentication yes`、`PubkeyAuthentication yes`、`MaxSessions 10`、`ClientAliveInterval 0`；`authorized_keys` 4 行 |
| 证书 | 6 张 LE（ai/bpstore/cc/chii/qa/<your-gateway-host>）；certbot.timer 每日两次 |
| dsh-edge 日志（近 3000 行） | **401×2583 全部是 `ChiiDock/1.0` 每 30 s 探测 `GET /`**（无 Cookie）；200×126；**502×122（隧道断开时段）**；499×34；403×6；**101×4（WS）**；302×2 |
| 热点路径 | `/api/credentials/describe`、`/api/agentPresets/list`、`/api/session/modelCatalog`、`/api/dynamicCordisRunner/*`、`/api/commands/list`、`/api/remote.mux`、`/api/web/listProviders`、`/api/schedule/catalog`、`/pwa/sw.js` |
| 验证 | `curl https://<your-gateway-host>/` → 401（H2）；VPS 回环 `curl 127.0.0.1:3088/` → 401；error.log 近期无 dsh 相关错误 |

## 3. 本机（WSL2 Kali 2025.3）

| 项 | 值 |
|---|---|
| dsh 栈进程树 | `supervise-dsh.sh`(flock 单例) → `node start.mjs --no-ui` → `dsh/bin.js web --no-open` / `gateway.mjs` / `ssh -N -T -R 3088:…`；2026-12-04 13:04 起 |
| 保活链 | Windows 计划任务 `\cc-remote-wsl-keepalive` 每分钟 → `C:\Users\ye\cc-remote-deploy\wsl-keepalive.vbs` → supervise-dsh.sh；systemd 在 WSL 已启用（mihomo 是 systemd 服务） |
| 受支持操作 | `~/dsh-remote-gate/ctl.sh status\|start\|stop\|restart`；**restart 会杀掉全部正在跑的 DSH 会话**——Android 工作不碰它 |
| 端口 | 3080 dsh、3088 gateway、7890 mihomo（`*:7890`）；3089 面板未开（`--no-ui`） |
| 代理 | `http_proxy=http://[::1]:7890`（supervise 导出；`no_proxy` 豁免 bigmodel/deepseek/weixin）；**IPv4 `127.0.0.1:7890` 被拒**；`~/.bashrc` 的 `proxy` 别名指向 Windows 侧 7897（另一条链路，勿混用） |
| 直连 | `dl.google.com`、`services.gradle.org` **不走代理也 200** |
| dsh CLI | 不在 PATH；入口 `~/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/lib/bin.js`；node `~/.local/node24/bin`（v24.22） |
| profile web | `cordis.yml` 空数组；`cordis.patch.yml` 配 GLM 多模型等；bundles：dsh-base、dsh-web-app、dshmarket 1.73.10、dsh-wechat、dsh-glm-*、2 个 `link:` 本地插件（workspace `dsh-plugins/`）；装在 `profiles/web/node_modules`（32 项） |
| JDK | `/usr/lib/jvm/`：11、**21**、25（默认 25）；用 21，免 sudo |
| Android | 无 gradle / sdkmanager / adb；`ANDROID_HOME`/`JAVA_HOME` 空；有 unzip/zip/git/curl |
| Windows 互操作 | `powershell.exe`/`cmd.exe` 可达；**无 adb、无 usbipd** → APK 复制到 `/mnt/c/<user>/` 手动安装 |
| 资源 | 4 核，3.8 GiB（可用 2.8），885 GB 空闲；同机跑 dsh/mihomo → Gradle 需限堆限并行 |

## 4. 对 M0 的约束与决策

1. **构建联网**：优先直连；若某仓库直连失败，再单独走 `[::1]:7890`（不要写 `127.0.0.1:7890`）。
2. **JDK**：`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`；不用 25。
3. **SDK**：装到 `~/Android/Sdk`（用户级），cmdline-tools → `platforms;android-35` + `build-tools;35.0.0`。
4. **Gradle**：`org.gradle.jvmargs=-Xmx1536m`、`org.gradle.workers.max=2`、`org.gradle.parallel=false`、Kotlin 编译 in-process，避免拖垮 dsh。
4a. **★ WSL2 Java 网络怪癖（实测 2026-12，M0 构建受阻的根因）**：
    - **回环**：本内核上 Java 对 IPv4-mapped 双栈监听 socket（`[::ffff:127.0.0.1]`）的回环连接一律被内核 RST（ECONNREFUSED）；curl/Node 正常。`preferIPv4Stack`（纯 IPv4 监听）同样失败。**唯一可用路径是纯 IPv6 回环 `[::1]`**。
    - **推论**：Gradle 守护进程握手必须 `org.gradle.jvmargs` 内带 `-Djava.net.preferIPv6Addresses=true`（守护进程才会绑 `[::1]`；fork 的守护进程不继承 `JDK_JAVA_OPTIONS`/`GRADLE_OPTS`，环境变量到不了它），客户端 shell 再补 `JDK_JAVA_OPTIONS="-Djava.net.preferIPv6Addresses=true"`。堆上限 1536m：曾试 `-Xmx2g` 导致客户端 JVM 被 OOM SIGKILL。
    - **代价**：该标志使 JVM 对 DNS 返回真 AAAA 的域名优先走 IPv6 且不回退（本机无全局 IPv6）→ `SocketException: 网络不可达`。实测：`repo.maven.apache.org` / `plugins.gradle.org` / `mirrors.cloud.tencent.com`（Cloudflare/Fastly/EdgeOne 真 AAAA）失败；`dl.google.com`、`maven.aliyun.com`（解析为 `::ffff:` v4-mapped，Java 视作 IPv4）正常。
    - **决策**：仓库全部用 v4-mapped 域名镜像——settings.gradle.kts 用 `dl.google.com/dl/android/maven2` + `maven.aliyun.com/repository/{public,gradle-plugin}`（均直连 200 验证）。此为本机权宜，非通用配置。
5. **真机**：构建产物复制到 `/mnt/c/<user>/` 下，手动安装；WSL2 无 USB。
6. **不碰 dsh 栈**：不重启 dsh/网关，不改 `config.json`、`.dsh-web-token`、`gateway.mjs`、Host/Origin 重写、按 IP 逻辑。
7. **协议 spike 用两条入口**：本机 `http://127.0.0.1:3088`（快，开发迭代）与公网 `https://<your-gateway-host>`（验证四跳 WS）。

## 5. 需用户批准的 VPS 改动（本轮未做）

| # | 改动 | 原因 | 风险 |
|---|---|---|---|
| V-1 | 宿主 nginx `<your-gateway-host>` server 块加 `client_max_body_size 128m;` 并 `nginx -t && systemctl reload nginx` | 否则经公网上传附件 >1 MB 在宿主层 413（边缘的 128m 形同虚设） | 无（只放宽体积上限；网关仍鉴权） |
| V-2 | 同块加 `add_header Strict-Transport-Security "max-age=31536000" always;` | d1/d2 观测无 HSTS | 无；若将来换回 http 会需清 HSTS |
| V-3（建议） | `ChiiDock/1.0` 探测改探 `/pwa/manifest.json`（免认证，200） | 现在探 `/` 永远 401，发现不了真实故障 | 无 |
| V-4（告知） | sshd `PasswordAuthentication yes` 对全网开放 22 | 暴力破解面 | 改动本身有锁死风险，需另行评估 |

## 6. 未核实项
- `/opt/dsh-edge/docker-compose.yml` 与 `wsl-keepalive.vbs` 内容未读（不影响 M0）。
- Windows 侧是否装过 Android Studio/SDK（`AppData\Local\Android`）未扫；`where adb` 未命中。
- mihomo 配置（`~/.config/mihomo/`）未读；仅实测 IPv4 回环拒连。
- 宿主 nginx `http{}` 级是否有 `client_max_body_size`（`nginx.conf` 顶层 grep 无命中，按默认 1 MB 处理）。
