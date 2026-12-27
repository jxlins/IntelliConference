<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { dateIssue, suggestDates } from '../core/workflow/planDates'
import { applied, blockers, type Impact } from '../core/workflow/planImpact'
import http from '../core/workflowHttp'
import { getConferenceId, conferenceLocation } from '../router/navigation'

interface WindowRow { code: string; name: string; start: string; end: string }
interface Item extends WindowRow { stage: string; role: string; completion: string; review: number }
interface Preview {
  impact?:Impact
  handoffs?: { code:string; description:string; status:string; assignee?:string }[]
  stages: WindowRow[]; items: Item[]; skipped: { code: string; name: string; reason: string }[]
  warnings: string[]; removed: string[]; missingRoles: string[]; added: number; retained: number
}
const router = useRouter()
const route = useRoute()
const key = getConferenceId(route.query)
const revision = ref(0)
const title = ref(key)
const api = ref('')
const busy = ref(false)
const problem = ref('')
const plan = ref<Preview>()
const blocked = computed(()=>blockers(plan.value?.impact))
const active = ref('')
const form = reactive({
  mode: 'ONSITE', zone: 'Asia/Shanghai', language: '中文',
  features: [] as string[],
  dates: {} as Record<string,string>,
})
const zones = (Intl as any).supportedValuesOf?.('timeZone') as string[] | undefined
const options = [
  ['papers','征文投稿'], ['publication','论文出版','papers'], ['externalNotice','外部平台通知录用结果','papers'],
  ['paid','收费注册'], ['early','早鸟价格','paid'], ['mail','使用会议邮箱'], ['sponsor','赞助与展商'],
  ['visa','签证支持','local'], ['food','餐饮','local'], ['hotel','住宿','local'], ['volunteers','志愿者'],
  ['tracks','多会场'], ['stream','直播与录制'], ['certificate','证书'], ['awards','评奖'],
] as const
const roles: Record<string,string> = {
  SECRETARY:'会议秘书',GENERAL_CHAIR:'大会主席',PROGRAM_CHAIR:'程序委员会主席',LOCAL_CHAIR:'地方主席',
  REGISTRATION_CHAIR:'注册主席',PUBLICITY_CHAIR:'宣传主席',PUBLICATION_CHAIR:'出版主席',FINANCE_OFFICER:'财务负责人',
}
const has = (code: string) => form.features.includes(code)
const available = (requires?: string) => !requires || (requires === 'local' ? form.mode !== 'ONLINE' : has(requires))
const milestones = computed(() => {
  const list = [{ id:'launch', label:'筹备启动' },{id:'start',label:'会议开始'},{id:'end',label:'会议结束'}]
  if (has('papers')) list.push({id:'submission',label:'投稿截止'},{id:'notice',label:'录用通知'},{id:'author',label:'作者注册截止'})
  if (has('paid') && has('early')) list.push({id:'early',label:'早鸟截止'})
  list.push({id:'registration',label:'常规注册截止'})
  if (has('papers') && has('publication')) list.push({id:'final',label:'终稿截止'},{id:'rights',label:'授权截止'},{id:'delivery',label:'出版交付'})
  return [...list,{id:'close',label:'预计结项'}]
})
const view = computed(() => plan.value?.items.filter(x => !active.value || x.stage === active.value) || [])
const display = (date: string) => new Intl.DateTimeFormat('zh-CN',{
  timeZone:form.zone,month:'2-digit',day:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit',hourCycle:'h23',
}).format(new Date(date))

const step = ref(1)
const root = ref<HTMLElement>()
const invalid = ref('')
const draftKey = ref('')
const draft = ref('')
const basicDates = ref('')
const modeNames: Record<string,string> = { ONSITE:'线下', ONLINE:'线上', HYBRID:'混合' }
const selectedServices = computed(() => options.filter(([code,,dep]) => has(code) && available(dep)).map(([,label]) => label))
const dateCount = computed(() => milestones.value.filter(m => form.dates[m.id]).length)
const groupNames = ['征文与出版','注册与联络','会场与参会服务']
const groups = computed(() => [options.slice(0,3),options.slice(3,7),options.slice(7)].map(
  rows => rows.filter(([, ,dep]) => available(dep)),
))

function go(target: number) {
  step.value = target
  problem.value = ''
  invalid.value = ''
  nextTick(() => {
    root.value?.scrollIntoView({ block:'start' })
    root.value?.focus({preventScroll:true})
  })
}

function nextDates() {
  if (!form.language.trim()) { problem.value = '请填写工作语言，例如中文或 English'; return }
  try { new Intl.DateTimeFormat('zh-CN', {timeZone:form.zone}) }
  catch { problem.value = '请选择有效的会议时区'; return }
  form.language = form.language.trim()
  go(2)
}

function saveDraft() {
  try {
    const raw = JSON.stringify(form)
    sessionStorage.setItem(draftKey.value, raw)
    draft.value = raw
    ElMessage.success('草稿已存到当前标签页，关闭标签页后会清除')
  } catch { ElMessage.error('浏览器未能保存草稿，请保留当前页面') }
}

async function restoreDraft() {
  try {
    const saved = JSON.parse(draft.value)
    if (!Array.isArray(saved.features) || !saved.dates || !modeNames[saved.mode]) throw new Error()
    if (JSON.stringify(form) !== draft.value) {
      const restore = await ElMessageBox.confirm('恢复草稿会替换当前填写的服务与日期。已应用的会议方案不会改变。','恢复本页草稿',
        {confirmButtonText:'恢复填写内容',cancelButtonText:'保留当前内容'}).catch(() => false)
      if (!restore) return
    }
    Object.assign(form,saved)
    go(1)
    ElMessage.success('已恢复本标签页的草稿，请核对后重新预览')
  } catch { ElMessage.error('草稿无法读取，请重新填写') }
}

function fillDates() {
  const proposed = suggestDates(form.dates, milestones.value.map(m => m.id))
  if (!Object.keys(proposed).length) {
    problem.value = '请先核对筹备启动、会议开始和结束，确保筹备早于开会'
    return
  }
  Object.assign(form.dates,proposed)
  ElMessage.success('已补齐空白日期，预览前请核对')
}

function dateError(id: string, message: string) {
  invalid.value = id
  problem.value = message
  nextTick(() => {
    const field = document.getElementById('date-' + id)
    field?.scrollIntoView({block:'center'})
    field?.querySelector('input')?.focus({preventScroll:true})
  })
}

function payload() {
  const features = options.filter(([code,,dep]) => has(code) && available(dep)).map(([code]) => code)
  const dates = Object.fromEntries(milestones.value.map(m => [m.id,form.dates[m.id] || '']))
  return { revision:revision.value,settings:{...form,features,dates} }
}
watch(form, () => { plan.value = undefined; active.value = ''; problem.value = ''; invalid.value = '' }, { deep:true })
onMounted(load)
async function load() {
  problem.value = ''
  busy.value = true
  try {
    const { data } = await http.get('/api/intelli-conf/v1/conference/' + encodeURIComponent(key))
    const info = data.data
    if (!info?.id || info.staffManager === false || info.currentState === 'ARCHIVED') {
      problem.value = '当前账号不能调整此会的方案，请核对管理权限及归档状态'
      return
    }
    title.value = info.title
    basicDates.value = [info.startTime,info.endTime].filter(Boolean).join(' 至 ')
    const url = `/api/conferences/${info.id}/plan`
    const profile = (await http.get(url)).data.data
    revision.value = profile.revision
    if (profile.settings) Object.assign(form, profile.settings)
    else {
      if (route.query.mode === 'HYBRID' || route.query.mode === 'ONLINE') form.mode = route.query.mode
      if (info.meetingZone) form.zone = info.meetingZone
      if (info.startTime) form.dates.start = info.startTime + ' 09:00:00'
      if (info.endTime) form.dates.end = info.endTime + ' 17:00:00'
      const fields: Record<string,string> = { launch:'createTime', submission:'paperSubmissionDeadline', notice:'notificationOfAcceptance',
        final:'cameraReadySubmission', early:'earlyBirdRegistration',start:'conferenceStartDate',end:'conferenceEndDate' }
      for (const [id,field] of Object.entries(fields)) if (info[field]) {
        form.dates[id] = String(info[field]).replace('T',' ').slice(0,19)
      }
    }
    draftKey.value = JSON.stringify(['planDraft',localStorage.getItem('username'),String(info.id),revision.value])
    try { draft.value = sessionStorage.getItem(draftKey.value) || '' } catch { /* Storage may be disabled. */ }
    api.value = url
  } catch(e:any) { problem.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
}
async function preview() {
  if (busy.value) return
  const missing = milestones.value.find(m => !form.dates[m.id])
  if (missing) return dateError(missing.id, '请填写' + missing.label)
  const issue = dateIssue(payload().settings.dates)
  if (issue) return dateError(issue[0]!,issue[1]!)
  busy.value = true
  problem.value = ''
  plan.value = undefined
  step.value = 2
  try {
    const result = (await http.post(api.value + '/preview',payload())).data.data
    if (!result?.items || !result?.stages) throw new Error('未能获取方案，请重新预览')
    plan.value = result
    go(3)
  } catch(e:any) {
    problem.value = e.response?.data?.message || e.message
    root.value?.scrollIntoView({block:'start'})
  }
  finally { busy.value = false }
}
async function apply() {
  if (busy.value || !plan.value || blocked.value.length) return
  const ok = await ElMessageBox.confirm(
    `新增或恢复 ${plan.value.added} 项，重新安排适用任务。取消 ${plan.value.removed.length} 项及其未发送计划。已完成记录保留，调整日期的已审批邮件须重新核对。`,
    '确认应用到本会议', {confirmButtonText:'应用方案',cancelButtonText:'返回检查',type:'warning'},
  ).catch(() => false)
  if (!ok || !plan.value || busy.value || blocked.value.length) return
  busy.value = true
  const sent={...payload(),expectedImpact:plan.value.impact}
  try {
    try {
      await http.post(api.value+'/apply',sent,{timeout:60000})
    } catch(e:any) {
      if (e.response) throw e
      const latest = await http.get(api.value).catch(()=>null)
      if (!latest || !applied(latest.data.data,sent))
        throw new Error('提交结果未确认，请刷新核对服务器方案版本，避免重复应用。')
    }
    try { sessionStorage.removeItem(draftKey.value) } catch { /* The next revision ignores old drafts. */ }
    ElMessage.success('会议方案已应用')
    await router.push(conferenceLocation('Dashboard',key))
  } catch(e:any) { problem.value = e.response?.data?.message || e.message; ElMessage.error(problem.value) }
  finally { busy.value = false }
}
</script>

<template>
  <main ref="root" tabindex="-1" class="wizard" v-loading="busy">
    <header>
      <div><small>{{ key }} · 办会方案 {{ revision ? 'v' + revision : '首次设置' }}</small><h1>{{ title }}</h1></div>
      <el-button @click="router.push(conferenceLocation('Dashboard',key))">返回工作台</el-button>
    </header>
    <template v-if="api">
      <div class="steps" aria-label="办会进度">
        <strong v-for="(label,i) in ['选择服务','安排日期','核对任务']" :key="label"
          :aria-current="step === i+1 ? 'step' : undefined">{{ i+1 }} · {{ label }}</strong>
      </div>
      <div class="draft">
        <span>草稿仅保留在当前标签页，关闭后清除。应用前不会改变任务。</span>
        <div>
          <el-button v-if="draft" @click="restoreDraft">恢复草稿</el-button>
          <el-button @click="saveDraft">保存草稿</el-button>
        </div>
      </div>
    </template>
    <el-alert v-if="problem" :title="problem" type="error" :closable="false">
      <el-button v-if="!api" @click="load">重试</el-button>
    </el-alert>
    <template v-if="api">
      <section v-if="step === 1">
        <h2>这场会议需要哪些服务？</h2>
        <p>只勾选本次需要的项目。未选收费注册时仍可安排免费注册。</p>
        <div class="grid">
          <label>举办方式
            <el-radio-group v-model="form.mode">
              <el-radio-button value="ONSITE">线下</el-radio-button><el-radio-button value="ONLINE">线上</el-radio-button><el-radio-button value="HYBRID">混合</el-radio-button>
            </el-radio-group>
          </label>
          <label>会议时区
            <el-select v-model="form.zone" filterable allow-create>
              <el-option v-for="zone in zones || ['Asia/Shanghai','Asia/Kuala_Lumpur','Europe/London','America/New_York']" :key="zone" :value="zone" />
            </el-select>
          </label>
          <label>工作语言<el-input v-model="form.language" maxlength="80" /></label>
        </div>
        <div v-for="(group,i) in groups" :key="i">
          <h3>{{ groupNames[i] }}</h3>
          <el-checkbox-group v-model="form.features" class="features">
            <el-checkbox v-for="[code,label] in group" :key="code" :value="code" border>{{ label }}</el-checkbox>
          </el-checkbox-group>
          <p v-if="i===0 && has('papers')">论文评审在外部平台进行。这里安排投稿截止、通知与材料交接。</p>
          <p v-if="i===2 && form.mode==='ONLINE'">线上会议已隐藏餐饮、住宿和签证选项。</p>
        </div>
        <div class="actions">
          <span>已选 {{ selectedServices.length }} 项服务，需确认 {{ milestones.length }} 个时间点</span>
          <el-button type="primary" @click="nextDates">下一步 · 安排日期 →</el-button>
        </div>
      </section>
      <section v-if="step === 2">
        <h2>安排关键日期 · 已填 {{ dateCount }}/{{ milestones.length }}</h2>
        <p>按 {{ form.zone }} 当地时间填写。更换时区不会自动换算时间，请重新核对。</p>
        <p v-if="basicDates">基本信息中的会期为 {{ basicDates }}。首次默认 09:00 开始、17:00 结束，可修改。改期后请同步更新会议信息。</p>
        <div class="help">
          <div>先确认筹备启动和会期，再补齐空白日期。建议按筹备时长分配各项截止时间，默认会后 14 天结项。已填值会保留。</div>
          <el-button :disabled="dateCount===milestones.length" @click="fillDates">补齐建议日期</el-button>
        </div>
        <div class="grid">
          <label v-for="m in milestones" :id="'date-'+m.id" :key="m.id">{{ m.label }}
            <el-date-picker v-model="form.dates[m.id]" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" placeholder="选择日期与时间" style="width:100%" />
            <small v-if="invalid===m.id" role="alert">{{ problem }}</small>
          </label>
        </div>
        <div class="actions">
          <el-button @click="go(1)">← 修改服务</el-button>
          <el-button type="primary" :disabled="busy" @click="preview">预览阶段和任务 →</el-button>
        </div>
      </section>
      <section v-if="step === 3 && plan">
        <h2>核对方案 · {{ plan.stages.length }} 个阶段 / {{ plan.items.length }} 项任务</h2>
        <p>{{ modeNames[form.mode] }} · {{ form.zone }} · {{ form.language }} · {{ selectedServices.join('、') || '基础会务' }}</p>
        <p>{{ form.dates.start }} 至 {{ form.dates.end }}</p>
        <p>新增或恢复 {{ plan.added }} 项 · 沿用 {{ plan.retained }} 项 · 取消 {{ plan.removed.length }} 项</p>
        <div v-if="plan.impact" class="impact">
          <strong>变更影响 · {{ plan.impact.changedDates.length }} 项任务调整日期</strong>
          <p v-for="line in blocked" :key="line" role="alert">{{ line }}</p>
          <p v-if="plan.impact.expiredExceptions">停用服务将使 {{ plan.impact.expiredExceptions }} 条待审或已批准的逐稿例外失效，恢复服务后需重新申请。</p>
          <p v-if="plan.impact.reassign.length">岗位已失效，请到工作台改派 · {{ plan.impact.reassign.join('、') }}</p>
          <p v-if="plan.impact.mailReview.length">请核对发送计划和既有回执 · {{ plan.impact.mailReview.join('、') }}</p>
          <details v-if="plan.impact.changedDates.length"><summary>查看调整日期的任务</summary>{{ plan.impact.changedDates.join('、') }}</details>
          <el-button text type="primary" :disabled="busy" @click="preview">重新核对影响</el-button>
        </div>
        <el-alert v-if="plan.missingRoles.length" type="warning" :closable="false"
          :title="'尚无可指派成员：'+plan.missingRoles.map(r=>roles[r] || r).join('、')" />
        <template v-if="plan.handoffs?.length">
          <h3>录用结果与注册交接</h3>
          <ol class="handoffs">
            <li v-for="step in plan.handoffs" :key="step.code">
              <el-tag :type="['岗位空缺','需改派'].includes(step.status) ? 'warning' : 'info'">{{ step.status }}</el-tag>
              <strong v-if="step.assignee">{{ step.assignee }}</strong>
              {{ step.description }}
            </li>
          </ol>
          <p>应用方案后，在工作台指派负责人。岗位空缺时，先邀请相应成员加入会议。</p>
        </template>
        <details v-if="plan.warnings.length" open><summary>日期提示（{{ plan.warnings.length }}）</summary><p v-for="msg in plan.warnings" :key="msg">{{ msg }}</p></details>
        <details v-if="plan.removed.length" open><summary>将取消的未完成任务</summary><p>{{ plan.removed.join('、') }}</p></details>
        <details><summary>未启用模板（{{ plan.skipped.length }}）</summary>
          <p v-for="row in plan.skipped" :key="row.code">{{ row.name }} · {{ row.reason }}</p>
        </details>
        <p>点选阶段可筛选任务，再点一次显示全部。当前显示 {{ view.length }} 项。</p>
        <div class="stages">
          <button v-for="stage in plan.stages" :key="stage.code" :aria-pressed="active === stage.code"
            @click="active = active === stage.code ? '' : stage.code">{{ stage.name }}<small>{{ display(stage.start) }} 至 {{ display(stage.end) }}</small></button>
        </div>
        <div class="compact-tasks">
          <article v-for="row in view" :key="row.code">
            <strong>{{ row.name }}</strong>
            <div>建议负责人 · {{ roles[row.role] || row.role || '待分配' }}{{ row.review ? ' · 需复核' : '' }}</div>
            <div>开始 · {{ display(row.start) }}</div>
            <div>截止 · {{ display(row.end) }}</div>
          </article>
        </div>
        <el-table class="wide-tasks" :data="view" max-height="440" stripe>
          <el-table-column label="任务" prop="name" min-width="180"/>
          <el-table-column label="建议负责人" width="154"><template #default="{row}">{{ roles[row.role] || row.role }}</template></el-table-column>
          <el-table-column label="开始" width="164"><template #default="{row}">{{ display(row.start) }}</template></el-table-column>
          <el-table-column label="截止" width="164"><template #default="{row}">{{ display(row.end) }}</template></el-table-column>
          <el-table-column label="复核" width="74"><template #default="{row}">{{ row.review ? '需要' : '—' }}</template></el-table-column>
        </el-table>
        <div class="actions">
          <el-button @click="go(2)">← 修改日期</el-button>
          <el-button type="primary" :disabled="busy || blocked.length>0" @click="apply">确认并应用方案</el-button>
        </div>
      </section>
    </template>
  </main>
</template>

<style scoped>
.wizard { max-width:1140px; margin:28px auto; padding:0 18px; color:#18364e; }
header,section { padding:24px; margin-bottom:18px; border:1px solid #dce6ee; border-radius:14px; background:white; }
header { display:flex; align-items:center; justify-content:space-between; gap:16px; background:#123955; color:white; }
h1 { font-size:24px; margin:8px 0 0; overflow-wrap:anywhere; }
h2 { font-size:18px; margin:0 0 16px; }
p,details { font-size:14px; color:#46647a; line-height:1.7; }
summary { cursor:pointer; margin:10px 0; }
.grid,.stages,.features { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,238px),1fr)); gap:16px; margin:18px 0; }
.features { grid-template-columns:repeat(auto-fit,minmax(min(100%,190px),1fr)); gap:8px; }
.features :deep(.el-checkbox) { margin:0; height:40px; }
label { display:grid; gap:8px; font-size:14px; }
.stages button { padding:14px; text-align:left; background:#f4f8fb; border:1px solid #dbe6ef; border-radius:8px; cursor:pointer; color:#18364e; font-weight:600; }
.stages small { display:block; font-weight:400; margin-top:6px; }
.handoffs { padding-left:22px; font-size:14px; line-height:1.8; overflow-wrap:anywhere }
.handoffs li { margin:8px 0 }
.impact { margin:12px 0; padding:14px; background:#f1f7fa; line-height:1.7; border-radius:10px; font-size:14px; overflow-wrap:anywhere }
.impact [role=alert] { color:#993511 }
.handoffs strong,.handoffs .el-tag { margin-right:6px }
.stages button[aria-pressed=true] { background:#164968; color:white; }
section > .el-button { margin-top:18px; }
@media(max-width:560px){header,section{padding:15px}.grid,.features,.stages{grid-template-columns:1fr}}
.wizard { --el-color-primary:#087568; scroll-margin-top:84px; outline:none }
.compact-tasks { display:none; max-height:55dvh; overflow:auto }
.compact-tasks article { padding:12px 4px; border-top:1px solid #dce6ee; font-size:14px; line-height:1.8; overflow-wrap:anywhere }
@media(max-width:820px) {
  .wide-tasks { display:none }
  .compact-tasks { display:block }
}
header { flex-wrap:wrap }
.steps { display:flex; gap:6px; margin-bottom:12px }
.steps strong { flex:1; text-align:center; padding:12px 0; border-bottom:3px solid #d6e2e9; color:#50657e }
.steps [aria-current] { color:#087568; border-color:#087568 }
.actions,.draft,.help { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:10px; font-size:14px; color:#435c72 }
.draft { margin-bottom:14px }
.help { padding:14px; border-radius:10px; background:#edf7f4 }
.help div { flex:1; min-width:min(220px,100%) }
.actions { padding-top:18px; border-top:1px solid #dce6ee; margin-top:20px }
.actions :deep(.el-button),.features :deep(.el-checkbox) { min-height:44px; margin:0 }
.features { grid-template-columns:repeat(auto-fit,minmax(min(100%,220px),1fr)) }
h3 { font-size:15px; margin:24px 0 0 }
label { min-width:0 }
label small { color:#a33619; font-size:14px }
@media(max-width:560px){.steps strong{font-size:13px}.wizard{padding:0 10px}.actions :deep(.el-button){flex:1}}
</style>
