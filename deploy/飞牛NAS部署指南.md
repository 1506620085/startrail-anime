# 星轨首次部署到飞牛 NAS

这份指南适用于已有 PostgreSQL、RustFS 和邮箱的局域网。只需在 NAS 上运行 Docker，无需另装 Java、Node.js 或 Mailpit。浏览器访问 Web，Web 转发请求给 API，Worker 在后台同步番剧。三个容器共用两份镜像。

以下示例假定 NAS 地址为 `192.168.1.50`、SSH 用户为 `nasuser`、网站端口为 `18088`。请按实际情况替换。**已有离线包就从第 1 步开始。只有 GitHub 源码请先看文末附录。**

## 1. 准备好 NAS

1. 在飞牛中启动 Docker，开启局域网 SSH。确认账号可以执行 sudo。离线包 `s61-otu4` 适用于 x86-64 的 Linux NAS。ARM 设备需按附录重新构建。
2. 确认 PostgreSQL 正在运行，记下映射到 NAS 的端口、库名和账号。保留现有番单时，**先备份原库**，使用原连接串中的库名。可在原数据库客户端运行 `SELECT current_database();` 核对。新安装可在管理工具中创建专用库 `startrail`，让 API 账号拥有该库及建表权限。首次启动会自动迁移表结构。避免同时启动两套应用连接同一库。
3. 在 RustFS 控制台创建私有桶 `startrail-media`，准备有该桶读写权限的应用密钥。已有海报请沿用原桶，迁机时同时还原数据库和桶中的原始对象路径。
4. QQ 邮箱开启 SMTP 服务并生成授权码。API 健康检查会连接邮箱，配置失败会影响整套应用启动。

## 2. 上传离线包并进入目录

在飞牛文件管理中将 ZIP 上传至自己的 Docker 项目目录，解压一次。保留里面的两个 tar 原样。打开含有下面文件的文件夹并复制它的实际路径，点开显示隐藏文件可看到 `.env.example`。

```text
startrail/
├── compose.yaml
├── .env.example
├── release.sh
├── smoke.sh
└── releases/
    ├── startrail-web-s61-otu4.tar
    ├── startrail-web-s61-otu4.tar.sha256
    ├── startrail-server-s61-otu4.tar
    └── startrail-server-s61-otu4.tar.sha256
```

在 Windows PowerShell 中连接 NAS。密码输入时不会显示字符。

```powershell
ssh nasuser@192.168.1.50
```

之后的命令均在 SSH 窗口执行。把第一行改成刚才复制的目录。重新登录时也需要先进入这里。

```sh
cd '/vol1/1000/docker/startrail'
pwd
ls -la
uname -m
sudo docker version
sudo docker compose version
```

确认看到 `release.sh`、`compose.yaml`、`releases`，架构为 `x86_64`，Docker 服务端可用，Compose 支持 `up --wait` 和健康检查的 `start_interval`。用下方脚本管理同一项目，无需在飞牛界面再创建一套容器。

## 3. 导入镜像

```sh
sudo sh release.sh import web s61-otu4
sudo sh release.sh import server s61-otu4
```

脚本会先校验 SHA-256 再导入，每条命令都应成功。遇到 `Checksum mismatch` 请重新传输匹配的 tar 和校验文件。只有换版本才需要重新导入。

## 4. 配置 .env

```sh
umask 077
test -e .env || cp .env.example .env
chmod 600 .env
vi .env
```

按 `i` 编辑，修改已有行，保留未提及的默认值。完成后按 Esc，输入 `:wq` 回车保存。也可以用飞牛文本编辑器修改同一份文件，保存为 UTF-8 的 `.env`。不要加 .txt 后缀，也不要上传到 GitHub。以下占位文字必须换成真实值。

### 局域网访问

```dotenv
WEB_BIND=192.168.1.50
WEB_PORT=18088
WEB_TARGET=8080
PUBLIC_URL=http://192.168.1.50:18088
SECURE_COOKIE=false
```

建议给 NAS 固定地址。仅在可信内网试用 HTTP，限制防火墙来源，不做公网端口转发。改端口时同步修改 PUBLIC_URL 和下文检查地址。邮件里的验证链接也使用 PUBLIC_URL。正式使用 HTTPS 请参阅同目录 README.md 的证书配置，并开启安全 Cookie。

### 数据库与发信

```dotenv
DB_URL=jdbc:postgresql://192.168.1.50:5433/startrail
DB_USER=startrail_api
DB_PASSWORD='替换为数据库密码'
WORKER_DB_USER=startrail_worker
WORKER_DB_PASSWORD='替换为后台账号密码'
SMTP_HOST=smtp.qq.com
SMTP_PORT=465
SMTP_SSL=true
SMTP_STARTTLS=false
SMTP_AUTH=true
SMTP_USERNAME=你的完整QQ邮箱
SMTP_PASSWORD='替换为邮箱SMTP授权码'
MAIL_FROM=你的完整QQ邮箱
```

5433 是示例宿主机端口，最后的 startrail 是库名。两个账号都需要实际存在。若只创建了一个专用库所有者，内网试运行时两组可先填相同的专用账号和密码，后续按手册分权。不要长期使用 PostgreSQL 超级用户。含美元符号或井号的密码用单引号包住。

### 海报、Bangumi 与同步

```dotenv
S3_ENDPOINT=http://192.168.1.50:9000
S3_REGION=us-east-1
S3_BUCKET=startrail-media
S3_ACCESS_KEY='替换为桶访问密钥ID'
S3_SECRET_KEY='替换为桶访问密钥'
POSTER_ORIGIN_ENABLED=true
BANGUMI_USER_AGENT='Startrail/s61-otu4 (contact: you@example.com)'
STARTRAIL_HTTP_PROXY=
SYNC_ENABLED=false
ARCHIVE_AUTO_ENABLED=false
```

将联系邮箱换成自己的。RustFS 填 S3 接口端口，不加桶名。容器内的 127.0.0.1 指向当前容器，数据库、对象存储和代理都要用容器可达的地址。

NAS 无法直连 Bangumi 时，先配置 NAS 上的代理服务，确保允许应用容器访问 HTTP CONNECT 端口。例如代理监听 7890 时填写 `STARTRAIL_HTTP_PROXY=http://192.168.1.50:7890`。此端口仅作示例，切勿照搬临时测试代理。留空表示直连，可先验证本地功能。仅浏览器能访问 Bangumi 无法保证容器可以下载海报。

## 5. 启动网站并检查

```sh
sudo sh release.sh check s61-otu4
sudo sh release.sh deploy s61-otu4
sudo sh release.sh status
sh smoke.sh http://192.168.1.50:18088
```

逐行运行，有错误就先看第 7 节。`check` 只验证镜像与编排配置。部署会先等 API 就绪，再启动其余服务，首次迁移可能要几分钟。检查表中 web、api、worker 均为 healthy，最后一条命令应输出 PASS。

用同一局域网的浏览器打开 **http://192.168.1.50:18088**，注册并点击验证邮件，登录后检查「我的番单」。部署后不再使用开发端口 15173。空库此时没有番剧是正常的。公开接口检查不包含发信、海报或同步。

## 6. 首次导入番剧

确认出站网络可用，给归档下载和解压预留数 GB 磁盘。用 `vi .env` 修改下列开关。

```dotenv
SYNC_ENABLED=true
LIVE_SYNC_ENABLED=true
LIVE_AUTO_ENABLED=true
ARCHIVE_AUTO_ENABLED=true
ARCHIVE_MONTHLY=true
```

```sh
sudo sh release.sh deploy s61-otu4
sudo env WEB_VERSION=s61-otu4 SERVER_VERSION=s61-otu4 docker compose --env-file .env -f compose.yaml logs --tail 80 -f worker
```

空库会在调度检查时安排归档任务，随后按月检查，改成 `ARCHIVE_MONTHLY=false` 可按周检查。已有归档且当前周期已更新时可能跳过。按 Ctrl+C 退出日志，容器继续运行。导入完成后搜索一部作品，打开详情，标记一集并刷新，确认进度保留。首次加载海报后检查 RustFS 桶里是否出现对象。

## 7. 启动失败或缺少海报

即使首次启动失败，没有 current 版本记录，也可以在部署目录查日志。

```sh
sudo env WEB_VERSION=s61-otu4 SERVER_VERSION=s61-otu4 docker compose --env-file .env -f compose.yaml ps -a
sudo env WEB_VERSION=s61-otu4 SERVER_VERSION=s61-otu4 docker compose --env-file .env -f compose.yaml logs --tail 100 api worker web
```

| 现象 | 先检查什么 |
| --- | --- |
| 找不到镜像或提示 Set WEB_VERSION | 两份镜像都要导入，版本与文件名一致。用 release.sh 启动 |
| API unhealthy | 查看 api 日志。数据库连接串要以 jdbc:postgresql:// 开头，核对库名、端口、授权和建表权限。SMTP 出现 EOF 时核对 465、SSL 和授权码 |
| NAS 上可访问，电脑打不开 | WEB_BIND 是否还为 127.0.0.1，NAS 地址是否正确，端口是否占用或被防火墙阻止 |
| 登录后会话丢失或验证链接打不开 | 核对 PUBLIC_URL 的协议、主机和端口，HTTP 下 SECURE_COOKIE 应为 false |
| 搜索为空 | 先检查是否连错库，再查同步总开关、自动归档、代理和 worker 日志 |
| poster 返回 503 | 查看 api 日志，核对 RustFS 的 S3 地址、私有桶权限、海报回源开关和代理。海报由 API 按需获取，单独启动 Worker 无法修复回源失败 |

改完配置重新执行 `sudo sh release.sh deploy s61-otu4`，再跑第 5 节检查。单纯 restart 不会重新读取 .env。

## 日后升级

备份数据库、RustFS、.env、证书和归档卷，保留旧镜像、项目名和 versions 目录。将新版本的 tar 和校验文件放入 releases，按第 3、5 步替换版本号导入和部署。若新版本调整了编排或脚本，也要同步更新这些文件。不要覆盖 .env 或使用 `down -v`。已有上一次成功版本时，可用 `sudo sh release.sh rollback` 回退镜像，数据库变更和配置需另行恢复。更多操作见同目录 README.md。

## 附录　只有 GitHub 源码时制作离线文件

在 Windows 上启动 Docker Desktop 的 Linux 容器模式。在项目根目录用 PowerShell 运行，构建机需能访问基础镜像仓库、npm 和 Maven Central。

```powershell
.\scripts\build-release.ps1 -Version 0.1.0-rc1
```

ARM64 设备加 `-Platform linux/arm64`。每次构建换新版本号。将 **deploy 目录下**的 compose.yaml、.env.example、release.sh、smoke.sh、README.md、https.conf.example 和本指南放入 NAS 的 startrail 目录，将 deploy/releases 中本次生成的两个 tar 和两个 .sha256 放入其 releases 子目录。确保脚本使用 LF 换行。不要复制个人 .env 或使用仓库根目录的开发用 compose.yaml。

回到第 2 步的 SSH 操作，后续所有命令和配置中的 `s61-otu4` 均替换为本次版本号，例如 `0.1.0-rc1`。镜像归档仅在本地生成，GitHub 源码不包含它们。
