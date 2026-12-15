# 会议官网邀请函 API

会议官网调用 Spring Boot 公开接口；Spring Boot 再转发到独立邀请函服务。邀请函服务建议与 Spring Boot 部署在同一台服务器或同一内网，不直接暴露到公网。

## 部署配置

Spring Boot 环境变量：

```text
INVITATION_SERVICE_URL=http://127.0.0.1:8766
INVITATION_ADMIN_URL=https://admin.example.org/invitation/
INVITATION_PUBLIC_API_BASE_URL=https://api.example.org
INVITATION_ALLOWED_ORIGINS=https://conference.example.org
INVITATION_RATE_LIMIT=20
```

邀请函服务与 Spring Boot 同机运行：

```powershell
python app.py --db invitation.sqlite3 --port 8766
```

邀请函服务单独部署时可使用 `--host 0.0.0.0`，但应通过防火墙只允许 Spring Boot 服务器访问。

在会议工作台右侧点击“邀请函获取”，配置邀请函服务中的会议 ID，保存并启用后，页面会生成该会议的公开接口密钥和完整调用地址。

## 录用查询

```http
POST /api/public/invitations/{conferenceId}/eligibility
Content-Type: application/json
X-Invitation-Key: 工作台生成的接口密钥

{
  "authorName": "作者姓名",
  "paperId": "文章ID"
}
```

成功响应：

```json
{
  "code": "0",
  "data": {
    "eligible": true,
    "paperId": "AI-001",
    "paperTitle": "论文名称"
  }
}
```

未录用、作者与文章不匹配时返回 `eligible: false`，不会返回其他论文信息。

## 获取 PDF

```http
POST /api/public/invitations/{conferenceId}/pdf
Content-Type: application/json
X-Invitation-Key: 工作台生成的接口密钥

{
  "authorName": "作者姓名",
  "paperId": "文章ID"
}
```

成功时返回：

```text
Content-Type: application/pdf
Content-Disposition: attachment; filename="invitation-AI-001.pdf"
```

请求失败时返回 JSON，并使用对应 HTTP 状态码：`400` 参数或资格不匹配、`401` 密钥无效、`404` 功能未启用、`429` 请求过于频繁、`502` 邀请函服务不可用。

## 官网 JavaScript 示例

```javascript
async function downloadInvitation(authorName, paperId) {
  const response = await fetch(
    'https://api.example.org/api/public/invitations/1/pdf',
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Invitation-Key': '工作台生成的接口密钥'
      },
      body: JSON.stringify({ authorName, paperId })
    }
  );

  if (!response.ok) {
    const error = await response.json();
    throw new Error(error.message || '邀请函生成失败');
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

公开接口密钥用于会议级隔离和撤销，不应授予后台管理权限。密钥会出现在会议官网前端代码中，因此仍需保留来源域名限制和频率限制。
