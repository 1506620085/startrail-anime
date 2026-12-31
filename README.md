<div align="center">

# 星轨 · Startrail

**一款可以放在自己 NAS 上的追番手帐。**

查一部番，记下看到哪一集，等下一话放送。

[界面预览](#界面预览) · [功能](#功能) · [飞牛 NAS 部署指南](deploy/飞牛NAS部署指南.md) · [快速部署](#快速部署) · [本地开发](#本地开发) · [项目文档](#项目文档)

</div>

星轨帮你管理想看、在看和看过的动画。你可以在电脑上整理番单，在手机上标记刚看完的一集，下次打开首页就能接着上次的进度走。每个账号都有独立的观看记录和私人观后感。

星轨只提供动画资料与观看记录，不提供视频播放或下载。

## 界面预览

![星轨桌面端设计预览，展示追番首页、当季新番和个人番单导航](docs/preview/desktop.jpg)

<details>
<summary>查看番剧详情与手机端设计</summary>

![番剧详情页设计，展示简介、放送信息与分集进度](docs/preview/details.jpg)

<p align="center">
  <img src="docs/preview/mobile.jpg" alt="星轨手机端首页设计" width="320">
</p>

</details>

以上为星轨的设计原型，使用示例数据。实际页面会根据本地目录、放送日期和个人进度变化。

## 功能

| 你想做的事 | 星轨如何处理 |
| --- | --- |
| 找到一部番 | 用中文名、原名、别名或 Bangumi ID 搜索，也可按季度、地区、发行形式和题材筛选。 |
| 补齐缺失资料 | 本地结果不全时可在 Bangumi 补搜。已有作品按来源 ID 补全，保留本站 ID 和个人记录。 |
| 整理番单 | 收藏可独立开关。待看、在看、已看随实际进度变化，也可以撤销误标。 |
| 记住看到哪一集 | 按集标记、跳集或一键追平。看过第 1、2、4 集后，星轨仍会提醒你补第 3 集。 |
| 安排本周追番 | 放送日历可只看待看和在看的作品。详情页分别显示下一集放送日期和下一集待看。 |
| 留下观后感 | 看过至少一集后就能写下私人笔记，同一账号可跨设备查看和编辑。 |

### 本地目录与 Bangumi 如何配合

输入搜索词时只查询本地目录。按回车确认后，默认的**智能搜索**会在本地没有结果时向 Bangumi 补搜。你也可以在账号偏好里切换为**联合搜索**或**仅本地**。如果已经找到正片，却没看到剧场版，仍可点“在 Bangumi 补搜”。

- **历史资料**由 [Bangumi Archive](https://github.com/bangumi/Archive) 建库。新快照整包读取，按差异写入数据库。用户显式补全的非空中文名、原名和简介会保留。
- **新番与分集**由 [Bangumi API](https://github.com/bangumi/api) 补充。启用后台同步后，近期放送和正在追的作品优先更新。
- **海报**进入可视区域后才请求。首次成功获取后存入私有 RustFS 桶，首页、番单和详情页共享同一份缓存。

## 快速部署

第一次在飞牛上安装，请按[飞牛 NAS 部署指南](deploy/飞牛NAS部署指南.md)操作。已有离线镜像可以跳过构建。下文适用于在同一台机器上构建和启动。

星轨使用一套 Docker Compose 管理三个应用容器。Web 托管 Vue 前端并代理 API，API 与 Worker 使用同一个后端镜像。只需对外发布 Web 端口。

| 服务 | 技术 | 职责 |
| --- | --- | --- |
| Web | Vue 3、TypeScript、Vite、Nginx | 页面、静态资源和反向代理 |
| API | Java 21、Spring Boot 4、MyBatis-Plus | 账号、番剧库、观看记录和海报 |
| Worker | Java 21、Spring Boot 4 | 归档导入、季度发现、分集和关联资料更新 |
| 数据存储 | PostgreSQL 16、RustFS | 站点数据与私有海报对象 |

**部署前准备**　需要 Docker Engine、Docker Compose v2、可从容器访问的 PostgreSQL 和 SMTP 服务。启用海报缓存还需准备 RustFS 私有桶及应用凭据。已有数据库请先备份，API 启动时会自动执行 Flyway 迁移。

> [!IMPORTANT]
> [deploy/compose.yaml](deploy/compose.yaml) 启动星轨应用。根目录的 [compose.yaml](compose.yaml) 仅用于本地开发依赖。应用编排不会替你新建数据库、对象存储或邮箱服务。

### 1. 构建镜像

在仓库根目录执行。以下示例使用本机构建的版本标签，部署时可换成自己的版本号。

```bash
docker build -f deploy/web.Dockerfile -t startrail-web:0.1.0-rc1 .
docker build -f deploy/server.Dockerfile -t startrail-server:0.1.0-rc1 .
```

### 2. 配置服务

```bash
cd deploy
umask 077
test -e .env || cp .env.example .env
chmod 600 .env
```

编辑 [环境变量模板](deploy/.env.example) 复制出的 `.env`。填入数据库地址、API 和 Worker 的数据库凭据、SMTP 发件信息以及 `BANGUMI_USER_AGENT`。容器里的 `127.0.0.1` 指向容器自身，请使用容器可访问的服务地址。

默认仅允许宿主机访问。要从手机或其他电脑打开，请同步调整 `WEB_BIND`、`WEB_PORT` 和 `PUBLIC_URL`。需要 HTTPS、Windows 构建、向 NAS 传输镜像或手动升级时，请参阅[部署手册](deploy/README.md)。

### 3. 启动并检查

```bash
sh release.sh check 0.1.0-rc1
sh release.sh deploy 0.1.0-rc1
sh release.sh status
sh smoke.sh http://127.0.0.1:18088
```

使用默认配置时，在宿主机浏览器打开 [http://127.0.0.1:18088](http://127.0.0.1:18088)。

### 4. 添加第一部番

新数据库的目录为空。先注册并验证邮箱，搜索一部作品，选择“在 Bangumi 补搜”，再点“导入并查看”。想先体验追番流程，可以只导入几部作品，无需等待完整归档。

| 需要的功能 | 在 deploy/.env 中设置 |
| --- | --- |
| 可见时下载并缓存海报 | 填好 S3 连接参数，设置 `POSTER_ORIGIN_ENABLED=true` |
| 自动发现新番、更新分集 | 设置 `SYNC_ENABLED=true`，保留 `LIVE_SYNC_ENABLED=true` 和 `LIVE_AUTO_ENABLED=true` |
| 建立历史番剧库并按月校正 | 设置 `SYNC_ENABLED=true`、`ARCHIVE_AUTO_ENABLED=true` 和 `ARCHIVE_MONTHLY=true` |

修改配置后重新执行相同版本的 `sh release.sh deploy` 命令。首次自动归档会下载数百 MB 的快照，并占用额外的数据库和临时磁盘空间。详见[同步策略与运维命令](docs/s5/同步与日历.md)。

## 本地开发

推荐使用 JDK 21、Node.js 24 和仓库内的 Maven Wrapper。请先按[开发与验证指南](docs/开发与验证.md)准备独立数据库、开发邮箱和环境变量。以下命令从仓库根目录执行，三个服务分别使用独立终端。

```bash
# 先启动 API，等待数据库迁移完成
cd server && bash mvnw spring-boot:run -Dspring-boot.run.profiles=api
```

```bash
# 需要运行后台任务时启动 Worker
cd server && bash mvnw spring-boot:run -Dspring-boot.run.profiles=worker
```

```bash
# 前端开发服务器
cd web && npm ci && npm run dev
```

默认开发地址为 [http://127.0.0.1:15173](http://127.0.0.1:15173)。每个后端进程只启用一个角色。前端源码位于 [web/src](web/src)。

## 项目文档

当前已完成 Docker 隔离部署验收。正式环境联调、长期同步观察、压力测试和异机恢复演练仍在计划中。

| 主题 | 文档 |
| --- | --- |
| 部署与维护 | [手动部署与回滚](deploy/README.md) · [Docker 验收记录](docs/s6/S6.1部署工程验收.md) |
| 账号与追番 | [账号与权限](docs/s2/账号与权限.md) · [个人追番](docs/s4/个人追番.md) |
| 数据与搜索 | [混合检索与补全](docs/s5/S5.1混合数据架构与验收.md) · [地区与分类](docs/s3/地区与分类设计.md) |
| 海报与迁移 | [番剧库与海报](docs/s3/番剧库与海报.md) · [存储与迁移设计](docs/星轨数据同步与海报存储设计.md) |
| 开发进度 | [开发计划](星轨开发计划.md) · [阶段记录](星轨阶段记录.md) · [OpenAPI](docs/s1/openapi.json) |

## 数据来源

感谢 [Bangumi 番组计划](https://bgm.tv/) 提供番剧资料。星轨是独立开发的项目，与 Bangumi 官方无隶属关系。番剧资料及图片的权利归各自权利人所有。使用或公开展示相关内容前，请查阅 [Bangumi 版权声明及开发者平台使用协议](https://bgm.tv/about/copyright)。
