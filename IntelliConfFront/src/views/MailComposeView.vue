<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useCompactTable } from '../core/data/listView'
import BusinessHeader from '../core/data/BusinessHeader.vue'
import { confirmOperation } from '../tools/confirmOperation'
import http from '../utils/http'
import ToolApproval from '../tools/ToolApproval.vue'
import { executionHeaders } from '../tools/execution'
import { conferenceLocation, getConferenceId } from '../router/navigation'

interface Participant {
  id: string | number
  name: string
  email: string
  institution?: string
  role: string
}

interface RecipientPayload {
  name: string
  email: string
}

interface MailTemplate {
  id: number
  conferenceId: number
  sceneCode: string
  templateName?: string
  subjectTemplate: string
  htmlTemplate?: string
  textTemplate?: string
  enabled?: boolean
}

const route = useRoute()
const router = useRouter()

const confShortName = computed(() => getConferenceId(route.query))
const conferenceTitle = ref('')
const conferenceId = ref<number | null>(null)

const loading = ref(false)
const feedback = ref<{message:string; type:'success'|'warning'|'error'|'info'}>()
const problem = ref('')
const compact = useCompactTable()
const sending = ref(false)
const worker = ref(false)
const approval = ref<InstanceType<typeof ToolApproval>>()
const manualEmails = ref('')
const requesting = computed(() => worker.value && !approval.value?.approved)
const recipients = computed(() => worker.value
  ? Array.from(new Set(manualEmails.value.split(/[\s,;，；]+/).filter(Boolean))).map(email => ({ name:'', email }))
  : selectedRows.value.map(item => ({name:item.name, email:item.email})))
const participants = ref<Participant[]>([])
const selectedRows = ref<Participant[]>([])
const keyword = ref('')

const templateLoading = ref(false)
const templateSaving = ref(false)
const templateDeletingIds = ref<Set<number>>(new Set())
const templates = ref<MailTemplate[]>([])
const templateForm = ref({
  sceneCode: '',
  templateName: '',
  subjectTemplate: '',
  htmlTemplate: '',
  textTemplate: '',
  enabled: true,
})

const form = ref({
  subject: '',
  contentBody: '',
})

const filteredParticipants = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return participants.value
  return participants.value.filter((item) => {
    return (
      (item.name || '').toLowerCase().includes(kw) ||
      (item.email || '').toLowerCase().includes(kw) ||
      (item.role || '').toLowerCase().includes(kw) ||
      (item.institution || '').toLowerCase().includes(kw)
    )
  })
})

async function apiGetConferenceByShortName(shortName: string) {
  const res = await http.get(`/api/intelli-conf/v1/conference/${shortName}`)
  return res.data.data
}

async function apiGetParticipantList(confId: number, current: number, size: number) {
  const res = await http.get('/api/intelli-conf/v1/participant/list', {
    params: { confId, current, size }
  })
  return res.data.data
}

async function apiSendBasicMail(payload: {
  confId: number | null
  subject: string
  contentBody: string
  recipients: RecipientPayload[]
}, headers: Record<string,string>) {
  const res = await http.post('/api/mail/basic-send', payload, { headers, timeout: 120000 })
  if (res.data.code !== '0') throw new Error(res.data.message || '发送失败')
  return res.data.data
}

async function apiListTemplates(confId: number) {
  const res = await http.get(`/api/conferences/${confId}/mail/templates`)
  return res.data.data
}

async function apiCreateTemplate(confId: number, payload: any) {
  const res = await http.post(`/api/conferences/${confId}/mail/templates`, payload)
  return res.data.data
}

async function apiDeleteTemplate(confId: number, templateId: number) {
  const res = await http.delete(`/api/conferences/${confId}/mail/templates/${templateId}`)
  return res.data.data
}

async function loadParticipants() {
  if (!conferenceId.value) return
  const size = 100
  let current = 1
  let pages = 1
  const rows: Participant[] = []

  do {
    const page = await apiGetParticipantList(conferenceId.value, current, size)
    rows.push(...(page.records || []))
    pages = Number(page.pages || 1)
    current += 1
  } while (current <= pages)

  participants.value = rows
}

async function loadTemplates() {
  if (!conferenceId.value) return
  templateLoading.value = true
  try {
    const result = await apiListTemplates(conferenceId.value)
    templates.value = result || []
  } catch (err: any) {
    ElMessage.error(err.response?.data?.message || '加载邮件模板失败')
  } finally {
    templateLoading.value = false
  }
}

async function loadData() {
  if (!confShortName.value) {
    ElMessage.error('缺少会议标识，无法加载邮件页面')
    return
  }

  loading.value = true
  try {
    problem.value = ''
    const conf = await apiGetConferenceByShortName(confShortName.value)
    if (conf.currentState === 'ARCHIVED') throw new Error('会议已归档，无法发送邮件')
    conferenceId.value = conf.id
    conferenceTitle.value = conf.title || conf.shortName || confShortName.value
    worker.value = !conf.organizer
    if (worker.value) return
    await loadParticipants()
    await loadTemplates()
  } catch (err: any) {
    problem.value = err.response?.data?.message || err.message || '加载邮件页面失败'
  } finally {
    loading.value = false
  }
}

function resetTemplateForm() {
  templateForm.value = {
    sceneCode: '',
    templateName: '',
    subjectTemplate: '',
    htmlTemplate: '',
    textTemplate: '',
    enabled: true,
  }
}

async function handleCreateTemplate() {
  if (!conferenceId.value) {
    ElMessage.error('会议信息未加载完成')
    return
  }

  const sceneCode = templateForm.value.sceneCode.trim()
  const subjectTemplate = templateForm.value.subjectTemplate.trim()

  if (!sceneCode) {
    ElMessage.warning('请输入邮件场景')
    return
  }
  if (!subjectTemplate) {
    ElMessage.warning('请输入邮件主题模板')
    return
  }

  templateSaving.value = true
  try {
    await apiCreateTemplate(conferenceId.value, {
      sceneCode,
      templateName: templateForm.value.templateName.trim() || undefined,
      subjectTemplate,
      htmlTemplate: templateForm.value.htmlTemplate.trim() || undefined,
      textTemplate: templateForm.value.textTemplate.trim() || undefined,
      enabled: templateForm.value.enabled,
    })
    ElMessage.success('模板已保存')
    resetTemplateForm()
    await loadTemplates()
  } catch (err: any) {
    ElMessage.error(err.response?.data?.message || '保存模板失败')
  } finally {
    templateSaving.value = false
  }
}

async function handleDeleteTemplate(template: MailTemplate) {
  if (!conferenceId.value) {
    ElMessage.error('会议信息未加载完成')
    return
  }

  try {
    await ElMessageBox.confirm(`确认删除模板「${template.templateName || template.sceneCode}」？`, '删除模板', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }

  templateDeletingIds.value.add(template.id)
  try {
    await apiDeleteTemplate(conferenceId.value, template.id)
    ElMessage.success('模板已删除')
    await loadTemplates()
  } catch (err: any) {
    ElMessage.error(err.response?.data?.message || '删除模板失败')
  } finally {
    templateDeletingIds.value.delete(template.id)
  }
}

function handleSelectionChange(rows: Participant[]) {
  selectedRows.value = rows
}

function handleBack() {
  router.push(conferenceLocation('Dashboard', confShortName.value,{resumeTask:route.query.fromTask}))
}

async function handleSend() {
  if (sending.value || problem.value) return
  if (!conferenceId.value) {
    ElMessage.error('会议信息未加载完成')
    return
  }
  if (!form.value.subject.trim()) {
    ElMessage.warning('请输入邮件主题')
    return
  }
  if (!form.value.contentBody.trim()) {
    ElMessage.warning('请输入邮件内容')
    return
  }
  if (recipients.value.some(r => !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(r.email))) {
    ElMessage.warning('请核对收件人地址')
    return
  }
  if (recipients.value.length === 0) {
    ElMessage.warning('请至少勾选一个发送对象')
    return
  }

  sending.value = true
  try {
    const payload = {
      confId: conferenceId.value,
      subject: form.value.subject.trim(),
      contentBody: form.value.contentBody.trim(),
      recipients: recipients.value,
    }

    if (worker.value && !approval.value) throw new Error('请先加载任务审批信息')
    const headers = approval.value?.headers() ?? executionHeaders(route.query)
    const context = route.fullPath
    const request = requesting.value
    const confirmed = await confirmOperation('核对发信信息', request ? '提交申请' : '确认发送', [
      request ? '本次只提交申请，不发送邮件。' : '确认后将发送邮件，请核对下列地址。',
      '会议 · ' + conferenceTitle.value, '主题 · ' + payload.subject,
      ...(worker.value ? [request ? '材料编号 · ' + approval.value?.material : '审批单 #' + approval.value?.approved] : []),
      '收件人 · ' + payload.recipients.length + ' 位', ...payload.recipients.map(r => r.email),
    ])
    if (!confirmed || context !== route.fullPath || payload.confId !== conferenceId.value) return
    const result = await apiSendBasicMail(payload, headers)
    if (worker.value) await approval.value?.refresh()
    if (request) {
      feedback.value = {type:'info',message:'发信申请已提交，尚未发送。获批后刷新审批并选择对应审批单。'}
    } else if (result) {
      feedback.value = {type:result.failCount ? 'warning' : 'success',
        message:`本次发送成功 ${result.successCount || 0} 封，失败 ${result.failCount || 0} 封。` + (result.failCount ? '请先核对失败地址，避免重复发送。' : '')}
    } else feedback.value = {type:'warning',message:'未收到发送结果，请先核对执行记录。'}
  } catch (err: any) {
    feedback.value = {type:'error',message:err.response?.data?.message || err.message || '请核对执行记录后再重试'}
  } finally {
    sending.value = false
  }
}

onMounted(() => {
  loadData()
})
</script>

<template>
  <div class="business-page mail-compose-page" v-loading="loading">
    <BusinessHeader title="写邮件" hint="填写主题与正文，选择收件人，再核对发送范围" :error="problem" :hide-refresh="!problem" @refresh="loadData" />
    <template v-if="conferenceId && !problem">
    <el-row :gutter="20">
      <el-col :xs="24" :lg="14">
        <div class="panel">
          <h3>邮件内容</h3>
          <el-form label-position="top">
            <el-form-item label="主题" required>
              <el-input v-model="form.subject" placeholder="请输入邮件主题" />
            </el-form-item>
            <el-form-item label="内容" required>
              <el-input
                v-model="form.contentBody"
                type="textarea"
                :rows="compact ? 6 : 12"
                placeholder="请输入邮件内容（支持 HTML）"
              />
            </el-form-item>
          </el-form>
        </div>
      </el-col>

      <el-col :xs="24" :lg="10">
        <div class="panel">
          <div class="recipient-head">
            <h3>发送对象</h3>
            <el-tag type="info">已选 {{ recipients.length }} 人</el-tag>
          </div>
          <el-input v-if="worker" v-model="manualEmails" type="textarea" :rows="10"
            placeholder="按行填写已核对的收件人邮箱。审批后请保持地址与顺序不变。" />
          <template v-else>
          <el-input
            v-model="keyword"
            clearable
            placeholder="搜索姓名/邮箱/角色"
            class="mb"
          />

          <el-table
            :data="filteredParticipants" row-key="id"
            max-height="360"
            border
            @selection-change="handleSelectionChange"
          >
            <el-table-column type="selection" reserve-selection width="50" />
            <el-table-column v-if="compact" label="收件人">
              <template #default="{row}"><div class="compact-row">
                <strong>{{ row.name }} · {{ row.role }}</strong><span>{{ row.email }}</span>
              </div></template>
            </el-table-column>
            <template v-else>
            <el-table-column prop="name" label="姓名" width="120" />
            <el-table-column prop="email" label="邮箱" min-width="220" />
            <el-table-column prop="role" label="角色" width="110" />
            </template>
          </el-table>
          </template>
        </div>
      </el-col>
    </el-row>

    <el-alert v-if="route.query.fromTask" type="info" :closable="false" title="此处为单次发信，不会完成任务或替代自动邮件计划。请先核对计划，避免重复通知。" />
    <ToolApproval v-if="worker && conferenceId" ref="approval" :conference-id="conferenceId" code="MAIL" />
    <el-alert v-if="feedback" :title="feedback.message" :type="feedback.type" show-icon @close="feedback=undefined" />
    <div class="actions">
      <span>已选 {{ recipients.length }} 位收件人</span>
      <el-button @click="handleBack">返回</el-button>
      <el-button type="primary" :loading="sending" @click="handleSend">{{ requesting ? '提交发信申请' : '发送邮件' }}</el-button>
    </div>
    <details v-if="!worker" class="templates">
      <summary>管理邮件模板</summary>
    <el-row :gutter="20" class="template-row">
      <el-col :xs="24" :lg="14">
        <div class="panel">
          <div class="panel-head">
            <h3>邮件模板</h3>
            <el-button size="small" :loading="templateLoading" @click="loadTemplates">刷新</el-button>
          </div>
          <el-form label-width="96px">
            <el-form-item label="场景编码" required>
              <el-input v-model="templateForm.sceneCode" placeholder="如 REVIEW_INVITE" />
            </el-form-item>
            <el-form-item label="模板名称">
              <el-input v-model="templateForm.templateName" placeholder="可选：用于识别模板" />
            </el-form-item>
            <el-form-item label="主题模板" required>
              <el-input v-model="templateForm.subjectTemplate" placeholder="如 评审邀请：{{conferenceName}}" />
            </el-form-item>
            <el-form-item label="HTML 正文">
              <el-input
                v-model="templateForm.htmlTemplate"
                type="textarea"
                :rows="6"
                placeholder="可选：HTML 正文模板"
              />
            </el-form-item>
            <el-form-item label="纯文本">
              <el-input
                v-model="templateForm.textTemplate"
                type="textarea"
                :rows="4"
                placeholder="可选：纯文本模板"
              />
            </el-form-item>
            <el-form-item label="是否启用">
              <el-switch v-model="templateForm.enabled" active-text="启用" inactive-text="停用" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="templateSaving" @click="handleCreateTemplate">保存模板</el-button>
              <el-button @click="resetTemplateForm">清空</el-button>
            </el-form-item>
          </el-form>
        </div>
      </el-col>
      <el-col :xs="24" :lg="10">
        <div class="panel">
          <div class="panel-head">
            <h3>模板列表</h3>
          </div>
          <el-table :data="templates" border height="360" v-loading="templateLoading">
            <el-table-column prop="templateName" label="名称" min-width="160" />
            <el-table-column prop="sceneCode" label="场景" width="140" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain">
                  {{ row.enabled ? '启用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100">
              <template #default="{ row }">
                <el-button
                  type="danger"
                  link
                  :loading="templateDeletingIds.has(row.id)"
                  @click="handleDeleteTemplate(row)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!templateLoading && templates.length === 0" description="暂无模板" />
        </div>
      </el-col>
    </el-row>

    </details>
    </template>
  </div>
</template>

<style scoped>
.mail-compose-page {
  max-width: 1360px;
  margin: 0 auto;
  padding: 24px;
}

.top-bar {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 16px;
}

.title-wrap h2 {
  margin: 0;
  font-size: 22px;
  color: #0f3d8f;
}

.title-wrap p {
  margin: 3px 0 0;
  color: #64748b;
  font-size: 13px;
}

.panel {
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 14px;
  padding: 16px;
}

.panel h3 {
  margin: 0 0 12px;
  font-size: 16px;
}

.recipient-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.template-row {
  margin-top: 20px;
}

.actions {
  margin-top: 18px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.mb {
  margin-bottom: 12px;
}
.actions { flex-wrap:wrap; align-items:center }
.actions span { margin-right:auto; color:#476071; font-size:14px }
.actions :deep(.el-button) { min-height:44px; margin:0 }
.templates { padding:16px; border:1px solid #dce5ed; background:white; border-radius:12px; margin-top:20px }
.templates summary { color:#087568; cursor:pointer; font-weight:600 }
.mail-compose-page :deep(.el-row) { row-gap:16px }
@media(max-width:760px){.panel{padding:12px}.mail-compose-page :deep(.el-col){min-width:0}}
</style>
