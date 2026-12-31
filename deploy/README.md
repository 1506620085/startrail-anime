# 星轨手动发布手册

首次安装请先看[飞牛 NAS 部署指南](飞牛NAS部署指南.md)，包含离线导入、配置示例和故障排查。

适用于 Linux Docker Engine 和 Compose v2。目录中的 compose.yaml 是应用编排，仓库根目录的 compose.yaml 仍用于开发基础服务。部署时只启动本目录的编排。正式数据库、RustFS、SMTP 和出站代理由部署环境提供。保留项目名和归档卷，避免更换目录后丢失卷关联。

## 1. 拓扑和数据

| 服务 | 镜像 | 运行身份 | 用途 |
| --- | --- | --- | --- |
| web | startrail-web | 101 | 托管 Vue，转发 /api，唯一对宿主机发布端口 |
| api | startrail-server | 10001 | api 角色，自动执行 Flyway，负责账号、搜索、邮件和海报 |
| worker | startrail-server | 10001 | worker 角色，使用独立数据库凭据，禁用 Flyway，无 Web 端口 |

同一套 Spring Boot 代码构建一次，两个进程各自拥有 JVM 与连接池。默认 Web 128 MiB，API 1 GiB，worker 1536 MiB。JVM 最大堆按容器内存的 60% 估算，实际容量待归档及并发压测调整。三者均使用只读根文件系统、临时 /tmp、去除 Linux capabilities、禁止提权，单服务日志轮转为 3 份各 10 MB。

worker 使用 Compose 命名卷 archive 持久化 /archive，保存清单、断点和归档文件。站点数据库和海报对象均在容器外。此卷不能替代数据库、RustFS 和映射清单的配套备份。不要用 down -v 做普通更新。

## 2. 构建与传输

以下用 0.1.0-rc1 举例，每次发布使用唯一的新版本。Windows Docker 需运行 Linux 容器，在项目根目录执行以下命令。构建机需要访问基础镜像仓库、npm 和 Maven Central。

```powershell
./scripts/build-release.ps1 -Version 0.1.0-rc1
```

脚本默认构建 linux/amd64，支持 -Component web 或 -Component server，-SkipExport 仅构建，-Platform linux/arm64 需要相应构建器并单独验收。产物在 deploy/releases，包含每个镜像的 tar 和 SHA-256 文件。哈希用于检测传输错误，镜像应来自可信构建机。

Linux 构建机可以直接在项目根目录执行以下等价命令。

```sh
docker build -f deploy/web.Dockerfile -t startrail-web:0.1.0-rc1 .
docker build -f deploy/server.Dockerfile -t startrail-server:0.1.0-rc1 .
sh deploy/release.sh export web 0.1.0-rc1
sh deploy/release.sh export server 0.1.0-rc1
```

构建上下文由根目录 .dockerignore 控制。服务端只复制 Java 源码、迁移和 [容器配置](container/application.yml)。开发环境 application*.yml、.local 和 .env 均不参与镜像。修改 Spring Boot 参数时需同时核对容器配置。前端执行 npm ci、类型检查与构建，后端构建跳过测试，发布前需单独跑回归。

把 deploy 下的 compose.yaml、release.sh、smoke.sh、.env.example、https.conf.example 与 releases 中选定的包及校验文件复制到 NAS 独立目录。不要覆盖现有 .env、versions 和 tls。以下命令在该目录执行。若构建和部署使用同一个 Docker 引擎，可以省略导出与导入。

```sh
sh release.sh import web 0.1.0-rc1
sh release.sh import server 0.1.0-rc1
```

## 3. 首次配置

仅首次创建配置并限制权限。手工编辑 .env 后再执行检查。运行 Compose 的 shell 不应保留开发用的同名环境变量，shell 变量会覆盖文件配置。不要将完整 docker compose config 输出或容器环境变量贴到日志。

```sh
umask 077
test -e .env || cp .env.example .env
chmod 600 .env
```

| 配置 | 要求 |
| --- | --- |
| PROJECT_NAME | 每个环境唯一，后续更新保持不变。示例为 startrail |
| DB_URL | JDBC 地址，例 jdbc:postgresql://db.example.invalid:5432/startrail。容器内 127.0.0.1 指向容器自己 |
| DB_USER、DB_PASSWORD | API 连接。当前 API 运行 Flyway，需要相应迁移权限，禁止直接使用数据库超级用户 |
| WORKER_DB_USER、WORKER_DB_PASSWORD | 同库的同步账号，需要心跳、目录、同步、缓存、统计及跟进视图相应权限，无需 SMTP 或 RustFS 凭据。正式分权在 S6.2 复核 |
| SMTP_HOST、SMTP_PORT、SMTP_USERNAME、SMTP_PASSWORD、MAIL_FROM | SMTP 和发件地址。QQ 邮箱填写授权码，465 使用 SSL 和认证，关闭 STARTTLS。SMTP 健康检查失败会阻止依赖服务首次启动 |
| S3_ENDPOINT、S3_REGION、S3_BUCKET、S3_ACCESS_KEY、S3_SECRET_KEY | 现有私有桶和仅限海报前缀的应用凭据，只有 API 接收。确认后才启用 POSTER_ORIGIN_ENABLED。POSTER_ADMIN_ID 留空禁用手工换图 |
| BANGUMI_USER_AGENT、STARTRAIL_HTTP_PROXY | 应用版本和实际联系方式。代理留空直连或填写可达的 HTTP CONNECT 地址。不要复用验收代理 |
| SYNC_ENABLED、LIVE_SYNC_ENABLED | 同步总开关与在线队列开关。初次启动总开关默认关闭，开启前确认数据库和网络 |
| LIVE_AUTO_ENABLED、ARCHIVE_AUTO_ENABLED、ARCHIVE_MONTHLY | 在线周期任务、归档自动检查、月检。默认自动归档关闭，月检开启。仅按需时关闭两个 AUTO 开关。已排队的任务仍可被消费 |
| WEB_BIND、WEB_PORT、WEB_TARGET、PUBLIC_URL、SECURE_COOKIE | 默认仅宿主机回环 HTTP。对内网开放时绑定指定 LAN 地址，PUBLIC_URL 与实际访问地址一致。HTTPS 使用下节配置 |
| API_MEMORY、WORKER_MEMORY、WEB_MEMORY 及各自 CPUS | 根据 NAS 资源设置上限，归档临时卷需另预留磁盘空间 |

密码包含美元符号或井号时用 Compose 单引号字面量。模板不存储真实凭据。Docker 管理员可读取容器环境，限可信运维人员使用。请先完成数据库、海报和配置备份，再连接正式库。

### 可选的 Nginx 直连 HTTPS

将 tls 目录设为容器 UID 101 可遍历，放入 fullchain.pem、privkey.pem，复制 https.conf.example 为 tls/https.conf。私钥限制为 UID 101 可读，证书配置只读挂载。将 WEB_TARGET 设为 8443，WEB_PORT 设为实际对外端口，PUBLIC_URL 使用对应 https 地址，SECURE_COOKIE=true。仅映射 TLS 端口，容器内 8080 继续用于本机健康检查。证书更新后重启 web 并验证。未配置 TLS 时保留空的 tls 目录。

Nginx 覆盖客户端传来的 Forwarded 与 X-Forwarded-* 相关地址、主机和协议头，API 使用框架处理转发信息。应用网络只接入可信服务，避免绕过 Nginx 直连 API。默认按直接访问 Web 处理。如果 NAS 前面另加反向代理，需按实际代理地址和 TLS 终止位置单独配置受信来源并复测限流，不能直接信任任意客户端提交的转发头。

## 4. 启动与复核

```sh
sh release.sh check 0.1.0-rc1
sh release.sh deploy 0.1.0-rc1
sh release.sh status
sh smoke.sh http://127.0.0.1:18088
```

check 仅核对镜像与 Compose 配置，不能替代外部依赖连通性检查。deploy 先停旧 worker，等待 API 完成迁移与健康检查，再启动依赖服务。首次启动数据库可能发生写入。默认只发布 Web 一个端口，smoke.sh 使用实际访问地址验证 SPA、静态缓存、响应头、API、CSRF、目录与管理端点隔离。使用 HTTPS 时客户端需信任对应证书。脚本可创建临时会话，不执行导入和业务写入。

API 健康检查使用容器内部 /actuator/health。worker 每分钟在数据库读取成功后写临时心跳，超过 150 秒判为不健康。Web 通过 /healthz 判断 Nginx 自身可用。健康检查不代表每个同步任务都成功，也不会自动重启仅被标记为 unhealthy 的进程。排查时同时查看任务积压与日志。Docker 守护进程重启时不会重新执行 Compose 依赖排序，涉及迁移的升级始终走发布脚本。

## 5. 更新和回滚

先构建并导入新版本，再按范围选择一条命令。web 仅替换前端。server 更换 API 与 worker，共用新镜像。deploy 可同时指定两个版本，顺序为 Web、Server。

```sh
sh release.sh web 0.1.0-rc2
sh release.sh server 0.1.0-rc2
sh release.sh deploy 0.1.0-rc3 0.1.0-rc3
```

脚本在 versions/current 保存最近一次健康启动的版本对，切换前保存 versions/previous。保留这两个版本对应的镜像及环境配置备份。每次更新后再次执行 smoke.sh。确认旧应用可兼容当前数据库、配置和同步任务后执行以下手动回滚。

```sh
sh release.sh rollback
sh release.sh status
```

回滚只切换镜像，不还原数据库、卷、证书或 .env。首次发布没有上一版。迁移失败或不兼容时保持 worker 停止，核对数据和备份后决定恢复策略，禁止直接用旧库覆盖新写入。一次只运行一个发布操作。查看日志或停服可先在部署目录执行以下命令。

```sh
read -r WEB_VERSION SERVER_VERSION < versions/current
export WEB_VERSION SERVER_VERSION
docker compose --env-file .env -f compose.yaml logs --tail 100 api worker web
docker compose --env-file .env -f compose.yaml stop
```

首次启动失败尚无 current 时，手动导出本次尝试的两个版本变量后查看日志。
