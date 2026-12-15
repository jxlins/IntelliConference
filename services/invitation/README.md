# 独立邀请函生成器

此目录是独立功能原型：组织者上传 Word `.docx` 或 `.pdf` 模板，参与者输入姓名和论文编号，服务端联合核对作者、论文、会议及录用状态。仅当论文状态为 `ACCEPTED` 时，才填充模板并返回可直接下载的 PDF。独立运行，不加载 Spring Boot，也不修改现有系统数据库。

人员、论文和录用状态可以在管理页面通过 `.xlsx` Excel 文件覆盖导入。远程会议官网可直接调用 `/api/eligibility` 和 `/api/generate`，详见 [REMOTE_API.md](REMOTE_API.md)。

## 启动

需要 Python 3.10+、lxml，以及已安装并可正常打开的 Microsoft Word（Windows）。也可通过 `INVITATION_SOFFICE` 环境变量指定 LibreOffice 的 soffice 可执行文件；安装的字体会影响 PDF 排版。请在当前登录用户的终端启动 Word 模式。

在本目录执行：

```powershell
python -m pip install -r requirements.txt
python app.py --demo --db demo.sqlite3
```

打开 http://127.0.0.1:8766 。`--demo` 仅在空库中写入示例会议、论文和作者。以上命令使用 `demo.sqlite3`；省略 `--db` 则使用本目录 `invitation.sqlite3`。可用 `--port 8767` 更换端口。一个端口仅允许运行一个实例。与 Spring Boot 分开部署时可加 `--host 0.0.0.0`，并通过防火墙仅允许 Spring Boot 服务器访问。

1. 组织者选择或新建会议，填写会议资料，上传 `.docx` 或 `.pdf` 文件并保存。页面提供 Word 和 PDF 示例模板，可下载编辑或直接使用。
2. 参与者选择对应会议，输入完整姓名和论文编号，点击“检查录用状态”。
3. 会议、姓名、论文编号、作者关系和 `ACCEPTED` 状态全部匹配后，页面显示论文标题并开放 PDF 生成。演示成功数据：`李四 / AI-001`；未录用数据：`张三 / AI-003`。
4. 点击“生成 PDF 邀请函”，等待转换后点击“下载 PDF 邀请函”。服务端直接返回 PDF，不需要手动打印或另存。浏览器支持时可直接预览，也可点击“打开 PDF”。

Excel 导入：在管理页面下载 `论文录用数据模板.xlsx`，填写后选择当前会议并点击“覆盖导入当前会议”。默认以 Excel 为当前会议的完整论文和作者数据源。

Word 支持占位符：`{{姓名}}`、`{{文章标题}}`（必填），以及 `{{会议名称}}`、`{{会议时间}}`、`{{会议地点}}`、`{{组织者}}`、`{{生成日期}}`。字段精确匹配，不包含空格。用户提供的 IEIR 模板可直接上传：系统会把 `[People]` 转为 `{{姓名}}`，把 `[Paper Title / Paper ID]` 转为 `{{文章标题}}`，其余内容和排版保持不变。论文编号只用于查询录用记录，不写入邀请函。

PDF 模板支持两种方式：

- 可填写表单：字段名使用 `name`/`姓名`、`paper_title`/`文章标题`。`paper_number`/`文章编号` 字段会被留空。生成时字段会写入并转为静态 PDF。
- 普通 PDF：页面上放置 `{{姓名}}`、`{{文章标题}}`，或 `[People]`、`[Paper Title]`、`[Paper Title / Paper ID]`。文章标题占位符应单独占一行，系统会使用该行剩余宽度。占位区域需为白色背景，论文编号占位符会被清空。

模板要求与排版行为：

- 支持普通 `.docx` 和 `.pdf`，最大10MB；旧版 `.doc` 请先在 Word 中另存为 `.docx`。不接收 TXT、加密文件、启用宏的文档、已签名 PDF，或包含脚本和嵌入附件的 PDF。
- 支持正文、表格、页眉页脚、脚注尾注及 Word 文本框中的文本占位符。一个占位符需位于同一段落；即使 Word 将其拆成多个文字样式片段，也能替换。
- 替换内容继承占位符第一个文字片段的样式，其他段落、表格、页面设置和嵌入图片保留；图片里的文字不参与替换。论文标题变长时会按 Word 排版规则换行或增页。
- 普通 PDF 是固定版式，不能像 Word 一样重排段落。系统会在预留宽度内缩放文字；小于6pt仍无法容纳时拒绝生成并提示改用 Word 或扩大占位区域。暂不支持旋转页面；最多20页。
- 未知字段、缺少必填字段、格式损坏会阻止保存，不会覆盖已保存的模板。上传前请接受或拒绝修订，将外部链接图片嵌入文件；不接受外部数据域、嵌入附件或 ActiveX。
- 每次生成使用独立临时目录，转换完成后清理中间 Word/PDF。原始模板作为数据库 BLOB 保存。转换串行执行，忙碌或失败会明确提示，不会回退成 HTML 下载。

## 数据与后续对接

当前使用真实 SQLite 查询，不是前端模拟。表结构由 app.py 初始化：

- `conferences(id, name, event_date, location, organizer, template)`：会议资料；旧 `template` 文本列仅保留用于兼容原型数据，不再用于生成。
- `word_templates(conference_id, filename, document, template_type)`：会议对应的 DOCX/PDF 模板；`template_type` 为 `DOCX` 或 `PDF`。旧数据库启动时自动增加该列，原有模板按 `DOCX` 迁移。
- `papers(id, conference_id, number, title, decision_status)`：会议论文；`decision_status` 使用 `PENDING`、`ACCEPTED` 或 `REJECTED`。只有 `ACCEPTED` 可生成邀请函。旧数据库启动时自动增加该列，默认值为 `PENDING`。
- `authors(id, paper_id, name, affiliation)`：论文作者；合作作者分别建记录，同一作者多篇论文对应多条记录。

组织者可以通过 SQLite 工具按以上结构导入实际论文及作者，先建会议再导入对应会议 ID 的论文。新建会议不会自动拥有演示论文。当前不提供论文录入界面。

录用决定写入示例：

```sql
UPDATE papers
SET decision_status = 'ACCEPTED'
WHERE conference_id = 1 AND number = 'AI-001';
```

处于 `PENDING` 或 `REJECTED` 的论文，以及姓名不属于该论文的请求，均不会返回论文标题或生成 PDF。

API：

- `GET /api/conferences`：会议资料与 template_filename，不返回模板二进制。
- `GET /api/health`：PDF 转换工具是否安装。
- `GET /api/sample-template`：下载示例 DOCX。
- `GET /api/sample-template.pdf`：下载普通 PDF 占位符示例。
- `GET /api/sample-data.xlsx`：下载人员、论文和录用状态 Excel 模板。
- `POST /api/conferences`：JSON 字段为 name/event_date/location/organizer，以及 template_filename/template_base64。可带 id 更新；已有模板时可省略文件字段，仅修改会议资料。文件扩展名决定模板类型。
- `POST /api/import-excel`：管理员接口，上传 base64 编码的 `.xlsx` 并覆盖或合并当前会议数据。
- `POST /api/eligibility`：JSON `{"conference_id":1,"name":"李四","paper_number":"AI-001"}`。仅在作者、论文编号、会议和录用状态全部匹配时返回论文标题；其他情况统一返回 `eligible: false`。
- `POST /api/generate`：JSON `{"conference_id":1,"name":"李四","paper_number":"AI-001"}`。服务端再次核验录用资格；成功返回 `Content-Type: application/pdf` 和 `Content-Disposition: attachment` 的 PDF 二进制，失败返回 JSON error。

远程启动可配置 `INVITATION_PUBLIC_API_KEY`、`INVITATION_ADMIN_API_KEY`、`INVITATION_ALLOWED_ORIGINS` 和 `INVITATION_RATE_LIMIT`。公开接口使用 `X-Invitation-Key`，管理写入接口使用 `X-Admin-Key`。

现有系统 `conf_potential_author.representative_papers` 是作者发现结果，并非已确认的参会投稿表，因此没有直接用它签发邀请函。正式接入时，需要把 `papers.decision_status` 映射到正式投稿系统的录用决定，再替换 eligibility / prepare_invitation 的数据访问层，迁移模板持久化，并接入现有登录和组织者权限。当前仍使用独立 SQLite 数据。

本原型仅监听本机，组织者和参与者区域用于演示流程，未实现角色鉴权。姓名和机构选择不能验证真实身份，正式上线需使用登录身份或邮件验证，避免同名误领。每次生成一篇论文对应一份邀请函。

## 验证

```powershell
python -m unittest -v
```

覆盖姓名与论文编号联合查询、录用状态、会议隔离、共同作者关系、未录用拒绝、SQL 注入输入、Word 旧占位符转换、跨样式字段替换、页眉/文本框、图片字节保留、普通 PDF 占位符、PDF 表单静态化、模板类型迁移、模板保存与错误回滚。

`qa_export.py` 是可选的真实 PDF 导出检查，需要额外安装 pypdf。日常运行不需要该开发依赖。
