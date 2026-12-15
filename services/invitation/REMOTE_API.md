# 独立邀请函服务远程访问

远程会议官网可以直接调用独立邀请函服务，不需要启动 IntelliConf Spring Boot。

## 启动服务

Windows 首次运行先双击 `启动邀请函生成器.bat` 安装环境并关闭服务，再执行：

```powershell
.\远程启动邀请函服务.ps1 -AllowedOrigins "https://conference.example.com"
```

脚本会要求输入：

- 公开接口密钥：会议官网请求 `X-Invitation-Key` 使用。
- 管理员密钥：上传模板、保存会议和导入 Excel 时使用。

Linux 或命令行部署：

```bash
export INVITATION_PUBLIC_API_KEY='replace-with-long-random-value'
export INVITATION_ADMIN_API_KEY='replace-with-another-long-random-value'
export INVITATION_ALLOWED_ORIGINS='https://conference.example.com'
export INVITATION_RATE_LIMIT='30'
python app.py --host 0.0.0.0 --port 8766 --db invitation.sqlite3
```

推荐用 Nginx 提供 HTTPS：

```nginx
server {
    listen 443 ssl;
    server_name invitation.example.com;

    client_max_body_size 15m;

    location / {
        proxy_pass http://127.0.0.1:8766;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 150s;
    }
}
```

## Excel 数据

管理页面下载 `论文录用数据模板.xlsx`，填写后上传。支持以下中文或英文字段：

- 论文编号、文章编号、论文ID、paper_id、paper_number
- 论文名称、文章标题、paper_title、title
- 录用状态、状态、decision_status、status
- 作者姓名、作者、author_name、name
- 作者机构、作者单位、affiliation、organization（选填）

录用状态支持 `ACCEPTED`、`PENDING`、`REJECTED`，也支持“已录用”“待审核”“未录用”。每位作者可以单独占一行；也可以在一个单元格中用分号、逗号或顿号分隔多个作者。

## 公开 API

录用查询：

```http
POST https://invitation.example.com/api/eligibility
Content-Type: application/json
X-Invitation-Key: 公开接口密钥

{
  "conference_id": 1,
  "name": "作者姓名",
  "paper_number": "文章ID"
}
```

成功响应：

```json
{
  "eligible": true,
  "paper_number": "AI-001",
  "paper_title": "论文名称"
}
```

获取 PDF：

```http
POST https://invitation.example.com/api/generate
Content-Type: application/json
X-Invitation-Key: 公开接口密钥

{
  "conference_id": 1,
  "name": "作者姓名",
  "paper_number": "文章ID"
}
```

成功返回 `Content-Type: application/pdf`。

## 官网 JavaScript

```javascript
async function downloadInvitation(name, paperId) {
  const response = await fetch('https://invitation.example.com/api/generate', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Invitation-Key': '公开接口密钥'
    },
    body: JSON.stringify({
      conference_id: 1,
      name,
      paper_number: paperId
    })
  });

  if (!response.ok) {
    const error = await response.json();
    throw new Error(error.error || '邀请函生成失败');
  }

  const blob = await response.blob();
  const url = URL.createObjectURL(blob);
  const link = Object.assign(document.createElement('a'), {
    href: url,
    download: `invitation-${paperId}.pdf`
  });
  link.click();
  URL.revokeObjectURL(url);
}
```

公开接口密钥会出现在会议官网前端代码中，它用于接口隔离和快速撤销，不是后台管理员凭据。请同时配置精确的 `INVITATION_ALLOWED_ORIGINS`、HTTPS 和频率限制。
