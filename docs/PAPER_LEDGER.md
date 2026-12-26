# 论文与作者

入口位于“会议数据 → 论文与作者”。组织者、秘书和程序主席可以导入，大会主席、出版主席可查阅。归档后只读。每行四列，按顺序从表格复制，不含表头。下列示例使用虚构邮箱。

```text
P-001	Example Paper	ACCEPTED	a@example.org;b@example.org
P-002	Another Paper	PENDING	b@example.org
```

1. 先将作者加入本会议的人员名册，确保每个邮箱只对应一位联系人。
2. 粘贴至多 500 行，每稿一行。按署名次序列出邮箱，状态使用 PENDING、ACCEPTED、REJECTED 或 WITHDRAWN。
3. 预览后确认。完全相同的论文会跳过。待决议稿可用相同编号、标题和作者顺序补录一次最终状态，预览显示“补录决议”，确认后 imported_by 记录本次操作人。其他变更、重号、重复作者、缺失或不唯一的邮箱会阻断整批。更正名单后重新预览。不会删除未列出的稿件。
4. 该功能仅建立主系统台账。录用状态由外部结果导入，独立邀请函数据库不会随之变化。系统不提供逐稿评审及决议复核。

## 数据库升级

空库初始化已在 [00_schema.sql](../deploy/init/00_schema.sql) 包含新表。存量库备份后，在目标库执行 [conf_paper.sql](../intelliconf/src/main/resources/database/conf_paper.sql)，核对 conf_paper 和 conf_paper_author 的主键分别包含会议和论文编号、会议和论文编号及署名顺序。脚本不改动已有成员和联系人。旧版本回滚可保留新表。如必须移除，先导出新增记录并确认备份可用，先移除关联表再移除论文表。

## 接口

以 /api/conferences/{conferenceId}/papers 为前缀。GET 返回论文列表，POST /preview 和 POST /confirm 接收相同的 JSON 内容。确认时重新检查当前数据库，遇到冲突整批拒绝。

```json
{"rows":[{"number":"P-001","title":"Example Paper","decision":"ACCEPTED","authors":["a@example.org","b@example.org"]}]}
```
