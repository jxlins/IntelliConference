<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import BusinessHeader from '../core/data/BusinessHeader.vue'
import RecordFilters from '../core/data/RecordFilters.vue'
import { matches, useCompactTable } from '../core/data/listView'
import http from '../core/workflowHttp'
import { conferenceLocation, getConferenceId } from '../router/navigation'

interface ConferenceInfo {
  organizer: boolean
  staffManager: boolean
  currentState: string
  id: number
  title: string
  shortName: string
}

interface CommitteeRole {
  roleDefId: number
  roleCode: string
  roleName: string
  committeeType?: string
  committeeName?: string
  roleDesc?: string
  isRequired?: number
  canAssignTask?: number
}

interface CommitteeInvitation {
  delegated: boolean
  invitationId: number
  sourceTaskId: number
  roleDefId: number
  inviteeName?: string
  inviteeEmail: string
  inviteeAffiliation?: string
  roleCode: string
  roleName: string
  committeeType?: string
  committeeName?: string
  invitationStatus: string
  sendCount?: number
  sentAt?: string
  acceptedAt?: string
  declinedAt?: string
  expiredAt?: string
}

interface CommitteeSummary {
  requiredRoleCount: number
  acceptedRequiredRoleCount: number
  totalInvitationCount: number
  sentCount: number
  acceptedCount: number
  declinedCount: number
  expiredCount: number
  canCompleteCommitteeTask: boolean
  missingRequiredRoles: Array<{ roleCode: string; roleName: string }>
}

const compact = useCompactTable()
const search = ref('')
const state = ref('')
const errorMessage = ref('')
const statuses: Record<string,string> = { DRAFT:'草稿', SENT:'等待回复', ACCEPTED:'已接受', DECLINED:'已拒绝', CANCELLED:'已撤销', EXPIRED:'已过期' }
const filtered = computed(() => invitations.value.filter(row =>
  (!state.value || state.value === row.invitationStatus)
  && matches(search.value,row.inviteeName,row.inviteeEmail,row.inviteeAffiliation,row.roleName)))
const route = useRoute()
const router = useRouter()

const confShortName = computed(() => getConferenceId(route.query))
const sourceTaskId = ref(0)
const taskStatus = ref('')
interface Contact { name: string; email: string; institution?: string }
const contacts = ref<Contact[]>([])
const selectedContact = ref('')
let searchVersion = 0
async function searchContacts(keyword: string) {
  const version = ++searchVersion
  if (!conference.value || !keyword.trim()) { contacts.value = []; return }
  try {
    const { data } = await http.get('/api/intelli-conf/v1/participant/list', {
      params: { confId: conference.value.id, keyword, current: 1, size: 30 },
    })
    if (version !== searchVersion) return
    const records: Contact[] = data.data?.records || []
    contacts.value = [...new Map(records.filter(c => c.email).map(c => [c.email, c])).values()]
  } catch { ElMessage.error('读取联系人失败，仍可手动填写') }
}
function chooseContact(email: string) {
  const item = contacts.value.find(c => c.email === email)
  form.value.inviteeName = item?.name || ''
  form.value.inviteeEmail = item?.email || ''
  form.value.inviteeAffiliation = item?.institution || ''
}
function returnToTask() {
  router.push(conferenceLocation('Dashboard', confShortName.value, { resumeTask: String(sourceTaskId.value) }))
}

const loading = ref(false)
const saving = ref(false)
const sending = ref(false)
const conference = ref<ConferenceInfo | null>(null)
const roles = ref<CommitteeRole[]>([])
const invitations = ref<CommitteeInvitation[]>([])
const summary = ref<CommitteeSummary | null>(null)

const form = ref({
  inviteeName: '',
  inviteeEmail: '',
  inviteeAffiliation: '',
  roleDefId: undefined as number | undefined,
})

function isSuccess(resp: any) {
  return resp?.success || resp?.code === '0'
}

async function loadConference() {
  const response = await http.get(`/api/intelli-conf/v1/conference/${confShortName.value}`)
  if (!isSuccess(response.data)) {
    throw new Error(response.data?.message || '读取会议信息失败')
  }
  conference.value = response.data.data
}

async function loadRoles() {
  const response = await http.get(`/api/conferences/${conference.value?.id}/committee/roles`)
  roles.value = (response.data.data || []).filter((r: CommitteeRole) => canEditRole(r.roleCode))
  if (!form.value.roleDefId && roles.value.length > 0) {
    form.value.roleDefId = roles.value[0]?.roleDefId
  }
}

async function loadInvitations() {
  const response = await http.get(`/api/conferences/${conference.value?.id}/committee/invitations`)
  invitations.value = response.data.data || []
}

async function loadSummary() {
  const response = await http.get(`/api/conferences/${conference.value?.id}/committee/setup-summary`)
  summary.value = response.data.data || null
}

async function loadPage() {
  if (!confShortName.value) {
    ElMessage.error('缺少会议标识')
    return
  }
  errorMessage.value = ''
  loading.value = true
  invitations.value = []
  sourceTaskId.value = 0
  summary.value = null
  roles.value = []
  form.value.roleDefId = undefined
  try {
    await loadConference()
    if (!conference.value?.staffManager || conference.value.currentState === 'ARCHIVED') {
      throw new Error('仅限未归档会议的创建者或受委托的会议秘书')
    }
    const tasks = await http.get(`/api/conferences/${conference.value!.id}/tasks/generated`)
    const task = tasks.data.data?.find((t: { taskCode: string }) => t.taskCode === 'CONFIRM_CONFERENCE_COMMITTEE')
    sourceTaskId.value = task?.taskId || 0
    taskStatus.value = task?.taskStatus || ''
    await Promise.all([loadRoles(), loadInvitations(), loadSummary()])
  } catch (error: any) {
    errorMessage.value = error.response?.data?.message || error.message || '加载委员名单失败'
  } finally {
    loading.value = false
  }
}

async function saveInvitation() {
  if (!conference.value?.id) return
  if (!sourceTaskId.value) {
    ElMessage.error('请先在流程设置中生成任务')
    return
  }
  saving.value = true
  try {
    const response = await http.post(`/api/conferences/${conference.value.id}/committee/invitations`, {
      sourceTaskId: sourceTaskId.value,
      inviteeName: form.value.inviteeName,
      inviteeEmail: form.value.inviteeEmail,
      inviteeAffiliation: form.value.inviteeAffiliation,
      roleDefId: form.value.roleDefId,
    })
    if (!isSuccess(response.data)) {
      ElMessage.error(response.data?.message || '保存邀请失败')
      return
    }
    ElMessage.success('草稿已保存，尚未发送')
    selectedContact.value = ''
    form.value.inviteeName = ''
    form.value.inviteeEmail = ''
    form.value.inviteeAffiliation = ''
    await Promise.all([loadInvitations(), loadSummary()])
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '保存邀请失败')
  } finally {
    saving.value = false
  }
}

async function sendInvitation(invitationId: number) {
  const item = invitations.value.find(row => row.invitationId === invitationId)
  if (!item || !conference.value?.id || sending.value) return
  const ok = await ElMessageBox.confirm(`将向 ${item.inviteeEmail} 发送「${conference.value.title}」的${item.roleName}邀请。`,
    '核对收件人和岗位', { confirmButtonText:'确认发送',cancelButtonText:'返回检查' }).catch(() => false)
  if (!ok) return
  sending.value = true
  try {
    const response = await http.post(`/api/conferences/${conference.value.id}/committee/invitations/${invitationId}/send`)
    if (isSuccess(response.data)) {
      ElMessage.success('邀请已发送')
      await Promise.all([loadInvitations(), loadSummary()])
      return
    }
    ElMessage.error(response.data?.message || '发送邀请失败')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '发送邀请失败')
  } finally { sending.value = false }
}

async function cancelInvitation(invitationId: number) {
  if (!conference.value?.id) return
  try {
    const response = await http.put(`/api/conferences/${conference.value.id}/committee/invitations/${invitationId}/cancel`)
    if (isSuccess(response.data)) {
      ElMessage.success('邀请已撤销')
      await Promise.all([loadInvitations(), loadSummary()])
      return
    }
    ElMessage.error(response.data?.message || '撤销邀请失败')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '撤销邀请失败')
  }
}

function canEditRole(code: string) {
  return !!conference.value?.organizer || !['SECRETARY', 'GENERAL_CHAIR', 'ORGANIZER'].includes(code)
}

function prepareRole(row: CommitteeInvitation) {
  form.value = { inviteeName: row.inviteeName || '', inviteeEmail: row.inviteeEmail,
    inviteeAffiliation: row.inviteeAffiliation || '', roleDefId: undefined }
  ElMessage.info('请选择新岗位并发送邀请，对方接受且完成交接后再解除原岗位')
  document.querySelector('.committee-page .el-form')?.scrollIntoView({ behavior: 'smooth' })
}

async function updateMember(row: CommitteeInvitation, action: 'delegate' | 'remove') {
  if (!conference.value || loading.value) return
  const label = action === 'remove' ? '解除岗位' : row.delegated ? '收回委托' : '授权管理'
  const detail = action === 'remove' ? '仅解除本岗位，未完成任务须先交接。'
    : row.delegated ? '收回管理权限，保留秘书岗位。' : '允许管理普通岗位、调整会议计划和指派任务。'
  if (!await ElMessageBox.confirm(row.inviteeEmail + ' · ' + row.roleName + '。' + detail, label,
    { confirmButtonText: label, cancelButtonText: '取消' }).then(() => true, () => false)) return
  const url = `/api/conferences/${conference.value.id}/committee/invitations/${row.invitationId}`
  loading.value = true
  try {
    if (action === 'remove') await http.delete(url)
    else await http.put(url + '/delegation', null, { params: { enabled: !row.delegated } })
    ElMessage.success(label + '成功')
    await loadPage()
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '操作失败')
  } finally {
    loading.value = false
  }
}

function getStatusType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'ACCEPTED') return 'success'
  if (status === 'DECLINED' || status === 'CANCELLED') return 'danger'
  if (status === 'SENT') return 'warning'
  return 'info'
}


onMounted(loadPage)
</script>

<template>
  <div class="committee-page business-page" v-loading="loading">
    <BusinessHeader title="委员会邀请" hint="先保存草稿，再核对收件人和岗位并发送邀请" :error="errorMessage" :busy="loading" @refresh="loadPage">
      <el-button v-if="sourceTaskId && !errorMessage" type="primary" @click="returnToTask">
        {{ taskStatus === 'COMPLETED' ? '查看组建记录' : '核对并提交组建任务' }}
      </el-button>
    </BusinessHeader>
    <el-alert v-if="!loading && !errorMessage && !sourceTaskId" title="请先生成会议任务，再邀请委员会成员" type="warning" :closable="false" />
    <template v-if="!errorMessage && !loading">
    <section v-if="summary" class="summary-grid">
      <div class="summary-card">
        <strong>{{ summary?.acceptedRequiredRoleCount || 0 }}/{{ summary?.requiredRoleCount || 0 }}</strong>
        <span>必需岗位已就位</span>
      </div>
      <div class="summary-card">
        <strong>{{ summary?.totalInvitationCount || 0 }}</strong>
        <span>全部邀请</span>
      </div>
      <div class="summary-card">
        <strong>{{ summary?.sentCount || 0 }}</strong>
        <span>已发送</span>
      </div>
      <div class="summary-card">
        <strong>{{ summary?.acceptedCount || 0 }}</strong>
        <span>已接受</span>
      </div>
    </section>

    <section v-if="summary?.missingRequiredRoles?.length" class="missing-panel">
      <h3>尚未就位的岗位</h3>
      <el-tag
        v-for="role in summary.missingRequiredRoles"
        :key="role.roleCode"
        type="danger"
        effect="plain"
      >
        {{ role.roleName }}
      </el-tag>
    </section>

    <el-alert v-if="sourceTaskId" type="info" :closable="false"
      :title="conference?.organizer ? '秘书接受邀请后，可在岗位管理中授权或收回委托。' : '已获管理委托。秘书和大会主席岗位由创建者管理。'"
      description="更换岗位时，先增邀新岗位。对方接受并交接待办后，再解除原岗位。" />
    <section v-if="sourceTaskId" class="content-grid">
      <div class="panel">
        <h2>邀请委员</h2>
        <el-form label-position="top">
          <el-form-item v-if="conference?.organizer" label="从名册选择">
            <el-select v-model="selectedContact" filterable remote clearable :remote-method="searchContacts"
              placeholder="搜索姓名或邮箱，也可手动填写" @change="chooseContact">
              <el-option v-for="c in contacts" :key="c.email" :value="c.email"
                :label="[c.name, c.email, c.institution].filter(Boolean).join(' · ')" />
            </el-select>
          </el-form-item>
          <el-form-item label="姓名">
            <el-input v-model="form.inviteeName" />
          </el-form-item>
          <el-form-item label="邮箱">
            <el-input v-model="form.inviteeEmail" />
          </el-form-item>
          <el-form-item label="单位">
            <el-input v-model="form.inviteeAffiliation" />
          </el-form-item>
          <el-form-item label="岗位">
            <el-select v-model="form.roleDefId" style="width: 100%">
              <el-option
                v-for="role in roles"
                :key="role.roleDefId"
                :label="`${role.roleName} (${role.committeeName || role.roleCode})`"
                :value="role.roleDefId"
              />
            </el-select>
          </el-form-item>
          <el-button type="primary" :disabled="!sourceTaskId || !form.roleDefId || !form.inviteeEmail.trim()" :loading="saving" @click="saveInvitation">保存草稿</el-button>
        </el-form>
      </div>

      <div class="panel">
        <h2>邀请记录</h2>
        <RecordFilters v-model="search" v-model:state="state" :options="statuses" placeholder="姓名、邮箱、单位或岗位" :count="filtered.length" :total="invitations.length" />
        <el-table :data="filtered" :empty-text="invitations.length ? '没有匹配的邀请' : '暂无邀请，保存后可在这里发送'" border stripe>
          <el-table-column v-if="compact" label="受邀人" min-width="140">
            <template #default="{row}"><div class="compact-row"><strong>{{ row.inviteeName }} · {{ statuses[row.invitationStatus] || row.invitationStatus }}</strong>
            <span>{{ row.inviteeEmail }}</span><span>{{ row.inviteeAffiliation }} · {{ row.roleName }}</span></div></template>
          </el-table-column>
          <template v-else>
            <el-table-column label="受邀人" min-width="165">
              <template #default="{row}"><div class="compact-row">
                <strong>{{ row.inviteeName }}</strong><span>{{ row.inviteeEmail }}</span><span>{{ row.inviteeAffiliation }}</span>
              </div></template>
            </el-table-column>
            <el-table-column label="岗位与状态" min-width="120">
              <template #default="{row}">{{ row.roleName }}<br>
                <el-tag :type="getStatusType(row.invitationStatus)" effect="plain">{{ statuses[row.invitationStatus] || row.invitationStatus }}</el-tag>
              </template>
            </el-table-column>
          </template>
          <el-table-column label="岗位管理" :width="compact ? 100 : 190" fixed="right">
            <template #default="{ row }">
              <template v-if="row.invitationStatus === 'ACCEPTED'">
                <el-button v-if="conference?.organizer && row.roleCode === 'SECRETARY'" link type="primary"
                  @click="updateMember(row,'delegate')">{{ row.delegated ? '收回委托' : '授权管理' }}</el-button>
                <el-button link type="primary" @click="prepareRole(row)">增调岗位</el-button>
                <el-button v-if="canEditRole(row.roleCode)" link type="danger" @click="updateMember(row,'remove')">解除岗位</el-button>
              </template>
              <el-button
                v-if="canEditRole(row.roleCode) && ['DRAFT', 'SENT', 'EXPIRED'].includes(row.invitationStatus)"
                text
                type="primary"
                :disabled="sending" @click="sendInvitation(row.invitationId)"
              >
                {{ row.invitationStatus === 'DRAFT' ? '发送邀请' : '重新发送' }}
              </el-button>
              <el-button
                v-if="canEditRole(row.roleCode) && ['DRAFT', 'SENT', 'EXPIRED'].includes(row.invitationStatus)"
                text
                type="danger"
                @click="cancelInvitation(row.invitationId)"
              >
                撤销邀请
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </section>
    </template>
  </div>
</template>

<style scoped>
.committee-page {
  max-width: 1440px;
  margin: 0 auto;
  padding: 24px;
}

.top-bar {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 20px;
}

.top-bar h1 {
  margin: 0;
  font-size: 24px;
}

.top-bar p {
  margin: 4px 0 0;
  color: #64748b;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}

.summary-card {
  display: grid;
  gap: 6px;
  padding: 18px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #fff;
}

.summary-card strong {
  font-size: 24px;
  color: #0f172a;
}

.summary-card span {
  color: #64748b;
}

.missing-panel {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 18px;
  padding: 16px;
  border: 1px solid #fecaca;
  border-radius: 12px;
  background: #fff1f2;
}

.missing-panel h3 {
  margin: 0;
  font-size: 15px;
}

.content-grid {
  display: grid;
  grid-template-columns:minmax(280px, 1fr) minmax(0, 2fr);
  gap: 18px;
}

.panel {
  padding: 18px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #fff;
}

.panel h2 {
  margin: 0 0 14px;
  font-size: 18px;
}

.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
}

@media (max-width: 1080px) {
  .summary-grid,
  .content-grid {
    grid-template-columns: 1fr;
  }
}
.panel,.summary-card { min-width:0 }
.content-grid { margin-top:16px }
.committee-page :deep(.el-alert--info) { color:#405a70 }
@media(max-width:760px){.summary-grid{grid-template-columns:repeat(2,minmax(0,1fr))}.panel{padding:12px}}
</style>
