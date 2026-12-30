# S1 与 S2 联调报告

2026-12-21 · [执行记录摘录](nas-results.txt) · [阶段总表](../../星轨阶段记录.md) · [接口契约](../s1/openapi.json)

**结论**　S2 用户与权限通过本次验收。S1 已补齐 NAS 连接、读写权限、独立客户端只读回读、新版构建和浏览器回归。Linux Docker 保卷重建通过，按手动部署方案完成 S1 验收。

## 环境与范围

- Windows、JDK 21.0.12.1、Maven Wrapper 3.9.2、Node.js 24.20.0。数据库为 NAS PostgreSQL 16.16，API、Vite、Mailpit 1.27.8 在本机回环地址运行。浏览器为 Playwright 驱动的 Edge，手机场景使用 390 像素视口。
- 在 NAS 单独创建 startrail_s12_1221a 用于 API 与浏览器，startrail_s12_1221b 用于后端测试。原有业务库未迁移。空库启动应用 V1 至 V7 全部迁移。另在随机测试 schema 先迁移至 V1 并写入标记，再升级至 V7，复跑新增迁移数为 0，原标记保留。该 schema 在用例结束时清理。
- 新建 RustFS 私有桶 startrail-s12-1221a，策略 s12poster1221a 只授予应用账号 s12app1221a 对该桶 posters/ 前缀的读写权限。保留两个隔离库、测试账号、桶和测试对象供后续复查。新生成的应用密钥位于未纳入版本控制的本机 .local/s12.pass，管理凭据未写入项目配置和报告。
- 使用现有数据库管理身份执行隔离库迁移与测试，生产数据库角色拆分不在本次验收范围。关闭后台同步和海报回源，无新归档下载或真实用户邮件投递。联调结束后停止测试进程，未重启 NAS 服务。

## 实测结果

| 项目 | 结果 |
| --- | --- |
| Maven verify | 11 项通过，0 失败、0 错误、0 跳过。含身份 7 项，以及 API、基础角色、worker、存储各 1 项 |
| RustFS | 私有前缀 Put、Head、Get 成功，匿名读与越前缀写返回 403。另起 Maven 进程以 S1_READ_ONLY=true 复查成功，两次 SHA-256 一致，详见执行摘录 |
| 邮件与健康检查 | 未启动收件箱时健康检查返回 503，启动后 UP。手动测试前启动 Mailpit 并等待就绪 |
| 身份接口 | 访客拒绝、缺少 CSRF、错误密码、会话轮换、退出重放、旧链接与过期链接、并发重置、两设备撤销、邮件失败和限流均通过 |
| 账号隔离 | 同一作品下，乙读取不到甲的笔记。乙在请求中附加甲的用户 ID 不能改写甲的笔记。会话与页面预期账号不符返回 401 |
| 会话重启 | 独立启动 API、登录、终止 JVM，再启用新 JVM。沿用同一浏览器 Cookie 读取 /me 返回 200 且账号匹配 |
| 前端 | 重新导出 27 条 OpenAPI 路径，生成 TypeScript，账号和 CSRF 类型改用生成结果。独立目录离线 npm ci、类型检查、4 项 Vitest 用例及 Vite 生产构建通过 |
| 浏览器 | 1440 和 390 像素导航、搜索、断连重试通过。真实 SMTP 经本机 Mailpit 收件，完成双账号注册、回跳原番单、跨标签换号、手机视口密码找回、退出及另一账号不受影响 |
| 缓存 | 退出和切换身份移除私人查询，保留公共目录。换号后迟到的会话响应无法覆盖新账号 |

## S1 容器重建补测

2026-12-21 15:12（北京时间），Linux x86_64 NAS，Docker Engine 28.5.2，Compose v2.40.3。使用独立项目 startrail_s1_d7p4sjvo、新建空卷和回环端口 55438、19580。未重建 NAS 原有服务。

首次启动时 Compose 提前展开 POSTGRES_USER，导致 PostgreSQL 健康检查失败。改为 `$$POSTGRES_USER` 后检查通过。V1 中文标记首次传输编码错误，改用原文件字节补齐写入。RustFS 签名请求增加载荷标头后写入成功。对[重建脚本](../../scripts/recreate-check.sh)执行 bash -n，在 SSH 中分步执行对应检查，使用 docker compose up -d --force-recreate --wait 保留卷重建。

| 服务 | 重建前 ID | 重建后 ID | 只读复查 |
| --- | --- | --- | --- |
| PostgreSQL 16 Alpine | ada8685186b0 | 346f75804883 | healthy，system_entries 的 app 标签仍为星轨 |
| RustFS 1.0.7 | e332d14f750a | 62796a370ea2 | 健康接口 200，签名读取成功，匿名读取 403 |

本次通过临时实例的签名凭据读写 posters/s1/fixture.bin，重建后仅回读。cmp 逐字节一致，两次 SHA-256 均为 `1a83cf88d033b4b58b32362090876b007488324df613ac5154fadccd789a277e`。应用账号权限由前次联调另行验证。验收后移除本次临时容器、网络、卷及工作目录，保留镜像缓存。

## 复现入口

- 后端使用 [IdentityTest](../../server/src/test/java/app/startrail/IdentityTest.java) 和 [StorageTest](../../server/src/test/java/app/startrail/StorageTest.java)。前端缓存用例见 [session.test.ts](../../web/src/session.test.ts)。
- 开发环境准备及端口见 [README](../../README.md)。[账号浏览器用例](../../web/account-smoke.cjs)需要本机 Mailpit 与独立开发库。设置 RESTART_JAR 为相对于 web 的 API 包路径可增加两次 JVM 启停测试，需保留本机 18181 端口并给子进程传入相同数据库与 SMTP 环境。
- 按 [README](../../README.md) 手动执行构建和回归测试。仅在隔离环境运行容器重建检查。
- 本次没有开展 S3 至 S5 的完整业务验收。数据库迁移成功不代表已完成历史建库、同步周期或海报迁机演练。
