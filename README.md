# IntelliConf 国际会议辅助系统

面向会议组织者，提供建会、里程碑、委员会、成员、任务和邮件管理。独立服务支持邀请函、参会证明与论文集下载。

## 目录结构

```text
IntelliConference/
├── IntelliConfFront/            Vue 3 + TypeScript 前端
│   └── src/                     页面、组件、路由与接口
├── intelliconf/                 Spring Boot 主后端
│   ├── src/main/java/           业务模块与 API
│   ├── src/main/resources/      配置、SQL 与 MyBatis 映射
│   ├── src/test/                后端测试
│   ├── docs/                    任务流程与网关说明
│   └── tools/                   工作流验证工具
├── services/
│   ├── invitation/              通用邀请函服务
│   └── ieir-invitation/         IEIR 作者服务、证书与论文集
├── tools/electronic-seal/       独立电子印章工具
├── deploy/                      Compose、Nginx、systemd、迁移和备份
└── docs/                        开发计划与操作指南
```

## 开发入口

[会议特征与排期、会务台账、注册签到、议程现场和工具中心](docs/PLAN_V2.md)

[会议主线与工具边界](docs/ORGANIZER_WORKFLOW.md) · [82 项任务逐条核对](docs/TASK_AUDIT.md)

[会议主流程验收与存量升级说明](docs/WORKFLOW_ACCEPTANCE.md)

后续迭代以 [全生命周期开发路线与进度](docs/ROADMAP.md) 为准。每项功能同步更新验收记录并单独提交。

- [开发进度与后续方案](docs/开发进度与后续方案.md) · [七阶段流程](intelliconf/docs/CONFERENCE_WORKFLOW.md) · [人员导入](docs/PARTICIPANT_IMPORT.md)
- [通用邀请函](services/invitation/README.md)由[官网网关](intelliconf/docs/INVITATION_API.md)调用，默认端口 8766。
- [IEIR 作者服务](services/ieir-invitation/README.md)由 Nginx 转发，systemd 使用端口 18766。两个服务使用独立数据库。
- [印章工具](tools/electronic-seal/README.md) · [数据库迁移](deploy/migrations/README.md) · [备份与恢复](deploy/backup/README.md)

升级存量数据库请先阅读 [论文台账](docs/PAPER_LEDGER.md) 和 [工具执行记录](docs/TOOL_EXECUTION.md)。两项均需新增数据表。

## 版本管理与验证

整个项目共用一个 Git 仓库。提交源码、依赖清单、锁文件、测试、虚构样例、数据库结构与运维脚本。密钥、真实名单、签章模板、运行库、论文、交付包、构建产物和本地开发记录留在仓库外。

升级旧部署前先备份 IEIR 的 assets 和运行库。新部署按服务说明单独提供模板和名单。测试使用虚构数据和通用示例模板。

| 工作目录 | 验证命令 |
| --- | --- |
| IntelliConfFront | `npm ci` 后执行 `npm run build` |
| intelliconf | `mvn test` |
| services/invitation | `python -m unittest discover` |
| services/ieir-invitation | `python -m unittest discover -s tests` |
| tools/electronic-seal | `mvn package` |

## Backend

Tech stack:

- Java 17
- Spring Boot 3.0.7
- MyBatis-Plus
- MySQL
- Redis
- Maven

Important backend paths:

```text
intelliconf/src/main/java/com/jxl/ai/intelliconf
intelliconf/src/main/resources/application.yml
intelliconf/src/main/resources/database
intelliconf/src/main/resources/mapper
```

Potential author discovery code is isolated under:

```text
intelliconf/src/main/java/com/jxl/ai/intelliconf/author_discovery
```

Run backend:

```bash
cd intelliconf
mvn spring-boot:run
```

Run backend tests:

```bash
cd intelliconf
mvn test
```

Database SQL files are in:

```text
intelliconf/src/main/resources/database
```

Apply the required SQL files to the MySQL database before starting features that depend on new tables.

## Frontend

Tech stack:

- Vue 3
- Vite
- TypeScript
- Element Plus
- Axios

Run frontend:

```bash
cd IntelliConfFront
npm ci
npm run dev
```

Type-check and build:

```bash
cd IntelliConfFront
npm run type-check
npm run build
```

## Potential Author Discovery

The potential author discovery feature can:

- Create a discovery job from conference topic keywords.
- Query OpenAlex and optionally Crossref.
- Extract public academic emails from allowed public pages and PDFs.
- Save only candidates with a trusted email.
- Keep discovered authors in pending review status.
- Approve a candidate into `conf_contact_pool` and `conf_member`.

Main APIs:

```text
POST /api/conferences/{conferenceId}/author-discovery/jobs
POST /api/author-discovery/jobs/{jobId}/run
GET  /api/author-discovery/jobs/{jobId}
GET  /api/conferences/{conferenceId}/potential-authors
POST /api/potential-authors/{authorId}/approve
POST /api/potential-authors/{authorId}/reject
```

Example:

```bash
curl -X POST "http://localhost:8080/api/conferences/1/author-discovery/jobs" \
  -H "Content-Type: application/json" \
  -d "{\"topicKeywords\":[\"Artificial Intelligence in Education\",\"Learning Analytics\"],\"yearFrom\":2021,\"yearTo\":2026,\"maxAuthors\":50,\"enableCrossref\":true,\"enableEmailExtraction\":true}"
```

Then run the returned job:

```bash
curl -X POST "http://localhost:8080/api/author-discovery/jobs/1/run" \
  -H "Content-Type: application/json" \
  -d "{\"enableCrossref\":true,\"enableEmailExtraction\":true}"
```

More tool documentation:

```text
docs/tools/potential-author-discovery.md
```
