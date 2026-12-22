<script setup lang="ts">
import MyShifts from '../core/data/MyShifts.vue'
import ConferenceStage from '../components/ConferenceStage.vue'
import { featuredMeeting, meetingStatus, portalDay } from '../core/portal'
import { computed, onBeforeUnmount, reactive, ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Calendar, Delete, EditPen, Location, Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import http from '../utils/http'
import { conferenceLocation } from '../router/navigation'

interface Conference {
  organizer: boolean
  shortName: string
  title: string
  startTime?: string
  endTime?: string
  currentState?: string
  setupStatus?: string
  province?: string
  city?: string
  country?: string
  address?: string
}

const router = useRouter()
const conferences = ref<Conference[]>([])
const loading = ref(false)
const today = ref(portalDay(Date.now()))
const featured = computed(() => featuredMeeting(conferences.value, today.value))
const ordered = computed(() => {
  const first = featured.value
  return first ? [first, ...conferences.value.filter(item => item !== first)] : conferences.value
})
const listError = ref('')
let revision = 0
let timer: number
const currentPage = ref(1)
const pageSize = ref(10)
const total = ref(0)
const deletingMap = ref<Record<string, boolean>>({})
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const mode = ref('ONSITE')

const conferenceForm = reactive({
  title: '',
  shortName: '',
  description: '',
  startTime: '',
  endTime: '',
  country: '中国',
  province: '',
  city: '',
  address: '',
})

const rules: FormRules = {
  title: [
    { required: true, message: '请输入会议名称', trigger: 'blur' },
    { min: 2, max: 100, message: '会议名称长度为 2-100 个字符', trigger: 'blur' },
  ],
  shortName: [
    { required: true, message: '请输入会议简称', trigger: 'blur' },
    { min: 2, max: 30, message: '会议简称长度为 2-30 个字符', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9-]+$/, message: '仅支持字母、数字和短横线', trigger: 'blur' },
  ],
  startTime: [{ required: true, message: '请选择会议开始日期', trigger: 'change' }],
  endTime: [{ required: true, message: '请选择会议结束日期', trigger: 'change' }],
  city: [{ required: true, message: '请输入举办城市', trigger: 'blur' }],
}

function isSuccess(resp: any) {
  return resp?.success || resp?.code === '0'
}

function getSetupLabel(status?: string) {
  if (status === 'TASK_GENERATED') return '工作台已就绪'
  if (status === 'STAGE_GENERATED') return '阶段已生成'
  if (status === 'DATES_COMPLETED') return '待生成阶段'
  return '待完善日期'
}

function getSetupType(status?: string): 'success' | 'warning' | 'info' {
  if (status === 'TASK_GENERATED') return 'success'
  if (status === 'STAGE_GENERATED') return 'success'
  if (status === 'DATES_COMPLETED') return 'warning'
  return 'info'
}

function formatDateRange(conf: Conference) {
  if (!conf.startTime && !conf.endTime) return '日期未设置'
  if (!conf.endTime) return conf.startTime || ''
  if (!conf.startTime) return `截至 ${conf.endTime}`
  if (conf.startTime === conf.endTime) return conf.startTime
  return `${conf.startTime} 至 ${conf.endTime}`
}

function formatLocation(conf: Conference) {
  const parts = [conf.country, conf.province, conf.city].filter(Boolean)
  return parts.join(' / ') || conf.address || '地点未设置'
}

async function loadConferences() {
  const request = ++revision
  listError.value = ''
  loading.value = true
  try {
    const response = await http.get('/api/intelli-conf/v1/conference/page', {
      params: {
        current: currentPage.value,
        size: pageSize.value,
        createUser: localStorage.getItem('username'),
      },
    })
    if (request !== revision) return
    if (isSuccess(response.data) && Array.isArray(response.data.data?.records)) {
      const pageData = response.data.data || {}
      conferences.value = pageData.records || []
      total.value = pageData.total || 0
      return
    }
    listError.value = response.data?.message || '加载会议列表失败'
  } catch {
    if (request === revision) listError.value = '会议列表加载失败，请检查网络后重试'
  } finally {
    if (request === revision) loading.value = false
  }
}

function enterConference(conf: Conference) {
  if (conf.organizer && conf.currentState !== 'ARCHIVED' && conf.setupStatus !== 'TASK_GENERATED') {
    router.push(conferenceLocation('ConferenceSetup', conf.shortName))
    return
  }
  router.push(conferenceLocation('Dashboard', conf.shortName))
}

function openCreateDialog() {
  dialogVisible.value = true
}

function goElectronicSeal() {
  router.push('/electronic-seal')
}

function setStartDate(date: string) {
  if (!conferenceForm.endTime) conferenceForm.endTime = date
  conferenceForm.startTime = date
}

function resetForm() {
  mode.value = 'ONSITE'
  formRef.value?.resetFields()
  Object.assign(conferenceForm, {
    title: '',
    shortName: '',
    description: '',
    startTime: '',
    endTime: '',
    country: '中国',
    province: '',
    city: '',
    address: '',
  })
}

async function submitConference() {
  if (!formRef.value || submitting.value) return
  await formRef.value.validate(async (valid) => {
    if (!valid) return
    if (new Date(conferenceForm.endTime) < new Date(conferenceForm.startTime)) {
      ElMessage.error('会议结束日期不能早于开始日期')
      return
    }

    submitting.value = true
    try {
      const response = await http.post('/api/intelli-conf/v1/conference', {
        ...conferenceForm,
        ...(mode.value === 'ONLINE' ? { country:'', province:'', city:'', address:'' } : {}),
        title: conferenceForm.title.trim(),
        shortName: conferenceForm.shortName.trim(),
        description: conferenceForm.description.trim() || undefined,
      })
      if (isSuccess(response.data)) {
        const shortName = conferenceForm.shortName.trim()
        const initialMode = mode.value
        ElMessage.success('会议已创建，接下来选择需要的服务')
        dialogVisible.value = false
        await router.push(conferenceLocation('ConferenceSetup', shortName, { mode: initialMode }))
        return
      }
      ElMessage.error(response.data?.message || '创建会议失败')
    } catch (error: any) {
      ElMessage.error(error.response?.data?.message || '创建会议失败')
    } finally {
      submitting.value = false
    }
  })
}

async function deleteConference(conf: Conference) {
  try {
    await ElMessageBox.confirm(`确定删除会议「${conf.title}」吗？此操作不可恢复。`, '删除会议', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }

  deletingMap.value = { ...deletingMap.value, [conf.shortName]: true }
  try {
    const response = await http.delete(`/api/intelli-conf/v1/conference/${conf.shortName}`)
    if (isSuccess(response.data)) {
      ElMessage.success('会议已删除')
      if (conferences.value.length === 1 && currentPage.value > 1) currentPage.value--
      await loadConferences()
      return
    }
    ElMessage.error(response.data?.message || '删除会议失败')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '删除会议失败')
  } finally {
    deletingMap.value = { ...deletingMap.value, [conf.shortName]: false }
  }
}

function logout() {
  localStorage.removeItem('token')
  localStorage.removeItem('username')
  router.push('/auth')
}

function handlePageChange(page: number) {
  currentPage.value = page
  loadConferences()
}

onMounted(() => {
  loadConferences()
  timer = window.setInterval(() => { today.value = portalDay(Date.now()) }, 60000)
})
onBeforeUnmount(() => {
  revision++
  window.clearInterval(timer)
})
</script>

<template>
  <div class="portal-page">
    <header class="portal-header">
      <div class="brand"><b>◈ IntelliConf</b><h1>我的会议</h1></div>
      <div class="header-actions">
        <el-button :icon="EditPen" size="large" @click="goElectronicSeal">电子印章</el-button>
        <el-button :icon="Plus" type="primary" size="large" @click="openCreateDialog">创建会议</el-button>
        <el-button size="large" @click="logout">退出登录</el-button>
      </div>
    </header>

    <main class="portal-content">
      <MyShifts />
      <el-skeleton v-if="loading" :rows="6" animated />
      <el-alert v-else-if="listError" type="error" :closable="false" :title="listError">
        <el-button @click="loadConferences">重新加载</el-button>
      </el-alert>
      <el-empty v-else-if="conferences.length === 0" description="暂无会议">
        <el-button :icon="Plus" type="primary" @click="openCreateDialog">创建第一个会议</el-button>
      </el-empty>

      <template v-else>
        <div class="summary">
          <strong>共 {{ total }} 场会议</strong>
          <span>{{ total > pageSize ? '本页优先展示近期会议 · ' : '' }}日期按北京时间计算</span>
        </div>
        <div class="conference-grid">
          <article
            v-for="conf in ordered"
            :key="conf.shortName"
            class="conference-card"
            :class="{ featured: conf === featured }"
          >
            <ConferenceStage v-if="conf === featured" class="stage" />
            <div class="phase">{{ meetingStatus(conf, today) }} · {{ conf.shortName }}</div>
            <div class="card-head">
              <div class="title-wrap">
                <h2>{{ conf.title }}</h2>
              </div>
              <el-tag v-if="conf.currentState !== 'ARCHIVED'" :type="getSetupType(conf.setupStatus)" effect="plain">
                {{ getSetupLabel(conf.setupStatus) }}
              </el-tag>
            </div>

            <div class="card-meta">
              <div>
                <el-icon><Calendar /></el-icon>
                <span>{{ formatDateRange(conf) }}</span>
              </div>
              <div>
                <el-icon><Location /></el-icon>
                <span>{{ formatLocation(conf) }}</span>
              </div>
            </div>

            <div class="card-footer">
              <el-button type="primary" class="enter" @click="enterConference(conf)">
                {{ conf.currentState === 'ARCHIVED' ? '查看归档' : conf.setupStatus === 'TASK_GENERATED' || !conf.organizer ? '进入工作台' : '继续设置' }} →
              </el-button>
              <el-button
                v-if="conf.organizer"
                :icon="Delete"
                type="danger"
                text
                :loading="deletingMap[conf.shortName]"
                @click.stop="deleteConference(conf)"
              >
                删除
              </el-button>
            </div>
          </article>
        </div>

        <div v-if="total > pageSize" class="pagination-wrap">
          <el-pagination
            v-model:current-page="currentPage"
            :page-size="pageSize"
            :total="total"
            layout="prev, pager, next" :pager-count="5"
            @current-change="handlePageChange"
          />
        </div>
      </template>
    </main>

    <el-dialog
      v-model="dialogVisible"
      title="创建会议 · 基本信息"
      width="min(640px, 94vw)"
      :close-on-click-modal="false"
      :show-close="!submitting" :close-on-press-escape="!submitting"
      @closed="resetForm"
    >
      <el-form ref="formRef" :model="conferenceForm" :rules="rules" label-position="top" :disabled="submitting" scroll-to-error @submit.prevent="submitConference">
        <p class="guide">先创建会议，再选择服务、安排日期。核对方案后才会生成任务。</p>
        <el-form-item label="举办方式">
          <el-radio-group v-model="mode">
            <el-radio-button value="ONSITE">线下</el-radio-button>
            <el-radio-button value="ONLINE">线上</el-radio-button>
            <el-radio-button value="HYBRID">混合</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="会议名称" prop="title">
          <el-input v-model.trim="conferenceForm.title" placeholder="例如 2027 未来教育论坛" clearable />
        </el-form-item>
        <el-form-item label="会议简称" prop="shortName">
          <el-input v-model.trim="conferenceForm.shortName" placeholder="例如 FEF-2027，限 2 至 30 个字母、数字或短横线" clearable />
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="开始日期" prop="startTime">
              <el-date-picker :model-value="conferenceForm.startTime" @update:model-value="setStartDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="结束日期" prop="endTime">
              <el-date-picker v-model="conferenceForm.endTime" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <template v-if="mode !== 'ONLINE'">
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="国家/地区">
                <el-input v-model="conferenceForm.country" clearable />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="省份">
                <el-input v-model="conferenceForm.province" clearable />
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="城市" prop="city">
            <el-input v-model.trim="conferenceForm.city" placeholder="会议举办城市" clearable />
          </el-form-item>
          <el-form-item label="详细地址">
            <el-input v-model="conferenceForm.address" placeholder="可选" clearable />
          </el-form-item>
        </template>
        <p v-else class="guide">线上会议无需填写举办城市或现场地址。</p>
        <el-form-item label="会议简介">
          <el-input v-model="conferenceForm.description" type="textarea" :rows="4" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitConference">创建并选择服务 →</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
:global(body:has(.portal-page)) { margin:0 }
.portal-page { --el-color-primary:#087568; min-height:100dvh; background:#f4f6fa; color:#182943;
  font:15px/1.5 system-ui,"Microsoft YaHei",sans-serif }
.portal-header,.header-actions,.brand,.summary { display:flex; align-items:center; gap:10px; flex-wrap:wrap }
.portal-header,.summary { justify-content:space-between }
.portal-header { padding:14px 5%; background:white; border-bottom:1px solid #dfe6ef }
.brand b { color:#087568; font-size:21px }
h1 { font-size:18px; margin:0; border-left:1px solid #dae2ea; padding-left:12px }
.header-actions :deep(.el-button) { margin:0; height:44px }
.portal-content { max-width:1152px; margin:auto; padding:24px }
.summary { margin-bottom:16px }
.summary span { font-size:13px; color:#52657b }
.conference-grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(300px,1fr)); gap:18px }
.conference-card { display:flex; flex-direction:column; gap:16px; padding:22px; background:white;
  border-radius:14px; border:1px solid #dfe6ef; box-shadow:0 4px 14px #12324a08; overflow-wrap:anywhere }
.guide { color:#52657b; margin:0 0 16px; line-height:1.6 }
.phase { font-size:14px; color:#087568; font-weight:600 }
.enter { min-height:44px }
.card-head,.card-footer,.card-meta div { display:flex; align-items:center; gap:8px }
.card-head,.card-footer { justify-content:space-between; flex-wrap:wrap }
h2 { margin:0; font-size:19px }
.card-meta { display:grid; gap:10px; color:#475569; font-size:14px }
.card-footer { margin-top:auto; padding-top:12px; border-top:1px solid #e1e8ef }
.pagination-wrap { display:flex; justify-content:center; padding:24px 0 }
.featured {
  grid-column:1/-1; position:relative; isolation:isolate; overflow:hidden; border:none;
  background:#102e45; color:white; border-radius:18px; padding:32px 4%; gap:12px;
}
.stage { position:absolute; bottom:0; right:0; width:58%; max-height:100%; z-index:-1 }
.featured .phase { color:#ffda91 }
.featured .card-head { align-items:flex-start; flex-direction:column; gap:8px }
.featured h2 { font-size:clamp(26px,3vw,40px); line-height:1.25 }
.featured .card-meta { display:flex; flex-wrap:wrap; color:#e0eff5; font-size:15px }
.featured .card-head,.featured .card-meta { max-width:53% }
.featured .card-footer { border:0; justify-content:flex-start; gap:12px }
.featured .enter { background:#ffda91; color:#182943; border:0; font-weight:600 }
.featured .enter:hover { background:#ffedc5 }
.featured :deep(.el-button--danger) { color:#ffe1db; --el-fill-color-light:#783c38 }
.featured :deep(.el-tag) { color:#c3f6ed; border:1px solid #85c7bf; background:transparent }
.conference-card:not(.featured) :deep(.el-tag--success) { color:#087568; border-color:#87cabe }
@media(min-width:769px) {
  .conference-card:only-child:not(.featured), .featured + .conference-card:last-child {
    grid-column:1/-1; display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; gap:8px;
  }
  .conference-card:only-child:not(.featured) .card-footer, .featured + .conference-card:last-child .card-footer {
    grid-area:1/2/4/3; border:0; padding:0; margin:0;
  }
}
@media(max-width:768px) {
  .portal-content { padding:14px 10px }
  .conference-grid { grid-template-columns:minmax(0,1fr) }
  .featured { padding:20px 18px 142px }
  .featured .card-head,.featured .card-meta { max-width:none }
  .stage { height:150px; width:300px; mask-image:linear-gradient(transparent,#000 20%) }
  .header-actions :deep(.el-button) { padding:8px; font-size:13px }
  .portal-page :deep(.el-col-12) { max-width:100%; flex-basis:100% }
}
</style>
