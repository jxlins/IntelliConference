<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../core/workflowHttp'
import { getConferenceId, conferenceLocation } from '../router/navigation'

interface WindowRow { code: string; name: string; start: string; end: string }
interface Item extends WindowRow { stage: string; role: string; completion: string; review: number }
interface Preview {
  stages: WindowRow[]; items: Item[]; skipped: { code: string; name: string; reason: string }[]
  warnings: string[]; removed: string[]; missingRoles: string[]; added: number; retained: number
}
const router = useRouter()
const key = getConferenceId(useRoute().query)
const revision = ref(0)
const title = ref(key)
const api = ref('')
const busy = ref(false)
const problem = ref('')
const plan = ref<Preview>()
const panel = ref<HTMLElement>()
const active = ref('')
const form = reactive({
  mode: 'ONSITE', zone: 'Asia/Shanghai', language: 'English',
  features: ['papers','publication','externalNotice','paid','early','mail','certificate'],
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
  const list = [{ id:'launch', label:'筹备启动' }]
  if (has('papers')) list.push({id:'submission',label:'投稿截止'},{id:'notice',label:'录用通知'},{id:'author',label:'作者注册截止'})
  if (has('paid') && has('early')) list.push({id:'early',label:'早鸟截止'})
  list.push({id:'registration',label:'常规注册截止'})
  if (has('papers') && has('publication')) list.push({id:'final',label:'终稿截止'},{id:'rights',label:'授权截止'},{id:'delivery',label:'出版交付'})
  return [...list,{id:'start',label:'会议开始'},{id:'end',label:'会议结束'},{id:'close',label:'预计结项'}]
})
const view = computed(() => plan.value?.items.filter(x => !active.value || x.stage === active.value) || [])
const display = (date: string) => new Intl.DateTimeFormat('zh-CN',{
  timeZone:form.zone,month:'2-digit',day:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit',hourCycle:'h23',
}).format(new Date(date))

function payload() {
  const features = options.filter(([code,,dep]) => has(code) && available(dep)).map(([code]) => code)
  const dates = Object.fromEntries(milestones.value.map(m => [m.id,form.dates[m.id]]))
  return { revision:revision.value,settings:{...form,features,dates} }
}
watch(form, () => { plan.value = undefined; active.value = ''; problem.value = '' }, { deep:true })
onMounted(async () => {
  busy.value = true
  try {
    const { data } = await http.get('/api/intelli-conf/v1/conference/' + encodeURIComponent(key))
    const info = data.data
    title.value = info.title
    const url = `/api/conferences/${info.id}/plan`
    const profile = (await http.get(url)).data.data
    revision.value = profile.revision
    if (profile.settings) Object.assign(form, profile.settings)
    else {
      const fields: Record<string,string> = { launch:'createTime', submission:'paperSubmissionDeadline', notice:'notificationOfAcceptance',
        final:'cameraReadySubmission', early:'earlyBirdRegistration',start:'conferenceStartDate',end:'conferenceEndDate' }
      for (const [id,field] of Object.entries(fields)) if (info[field]) {
        form.dates[id] = String(info[field]).replace('T',' ').slice(0,19)
      }
    }
    api.value = url
  } catch(e:any) { problem.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
})
async function preview() {
  const missing = milestones.value.find(m => !form.dates[m.id])
  if (missing) { ElMessage.warning('请填写' + missing.label); return }
  busy.value = true
  problem.value = ''
  plan.value = undefined
  try {
    plan.value = (await http.post(api.value + '/preview',payload())).data.data
    setTimeout(() => panel.value?.scrollIntoView({behavior:'smooth'}),50)
  } catch(e:any) { problem.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
}
async function apply() {
  if (!plan.value) return
  const ok = await ElMessageBox.confirm(
    `新增或恢复 ${plan.value.added} 项，重新安排适用任务。取消 ${plan.value.removed.length} 项及其未发送计划。已完成记录保留，调整日期的已审批邮件须重新核对。`,
    '确认应用到本会议', {confirmButtonText:'应用方案',cancelButtonText:'返回检查',type:'warning'},
  ).catch(() => false)
  if (!ok || !plan.value) return
  busy.value = true
  try {
    await http.post(api.value+'/apply',payload(),{timeout:60000})
    ElMessage.success('会议方案已应用')
    await router.push(conferenceLocation('Dashboard',key))
  } catch(e:any) { problem.value = e.response?.data?.message || e.message; ElMessage.error(problem.value) }
  finally { busy.value = false }
}
</script>

<template>
  <main class="wizard" v-loading="busy">
    <header>
      <div><small>{{ key }} · 会议方案 {{ revision ? 'v' + revision : '' }}</small><h1>{{ title }}</h1></div>
      <el-button @click="router.push(conferenceLocation('Dashboard',key))">返回工作台</el-button>
    </header>
    <el-alert v-if="problem" :title="problem" type="error" :closable="false" />
    <template v-if="api">
      <section>
        <h2>01　会议形式与服务范围</h2>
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
        <el-checkbox-group v-model="form.features" class="features">
          <template v-for="[code,label,dep] in options" :key="code">
            <el-checkbox v-if="available(dep)" :value="code" border>{{ label }}</el-checkbox>
          </template>
        </el-checkbox-group>
        <p v-if="has('papers')">论文评审由外部平台办理。这里只跟踪对接、签收、结果核对和通知交接。</p>
      </section>
      <section>
        <h2>02　确认关键日期</h2>
        <p>按 {{ form.zone }} 当地时间填写。更改时区后请核对所有日期。预计结项是计划目标，办结后可提前归档。</p>
        <div class="grid">
          <label v-for="m in milestones" :key="m.id">{{ m.label }}
            <el-date-picker v-model="form.dates[m.id]" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" placeholder="选择日期与时间" style="width:100%" />
          </label>
        </div>
        <el-button type="primary" size="large" @click="preview">预览阶段和任务</el-button>
      </section>
      <section ref="panel" v-if="plan">
        <h2>03　核对方案 · {{ plan.stages.length }} 个阶段 / {{ plan.items.length }} 项任务</h2>
        <p>新增或恢复 {{ plan.added }} 项 · 沿用 {{ plan.retained }} 项 · 取消 {{ plan.removed.length }} 项</p>
        <el-alert v-if="plan.missingRoles.length" type="warning" :closable="false"
          :title="'尚无可指派成员：'+plan.missingRoles.map(r=>roles[r] || r).join('、')" />
        <details v-if="plan.warnings.length"><summary>日期提示（{{ plan.warnings.length }}）</summary><p v-for="msg in plan.warnings" :key="msg">{{ msg }}</p></details>
        <details v-if="plan.removed.length" open><summary>将取消的未完成任务</summary><p>{{ plan.removed.join('、') }}</p></details>
        <details><summary>未启用模板（{{ plan.skipped.length }}）</summary>
          <p v-for="row in plan.skipped" :key="row.code">{{ row.name }} · {{ row.reason }}</p>
        </details>
        <div class="stages">
          <button v-for="stage in plan.stages" :key="stage.code" :aria-pressed="active === stage.code"
            @click="active = active === stage.code ? '' : stage.code">{{ stage.name }}<small>{{ display(stage.start) }} 至 {{ display(stage.end) }}</small></button>
        </div>
        <el-table :data="view" max-height="440" stripe>
          <el-table-column label="任务" prop="name" min-width="180"/>
          <el-table-column label="建议负责人" width="154"><template #default="{row}">{{ roles[row.role] || row.role }}</template></el-table-column>
          <el-table-column label="开始" width="164"><template #default="{row}">{{ display(row.start) }}</template></el-table-column>
          <el-table-column label="截止" width="164"><template #default="{row}">{{ display(row.end) }}</template></el-table-column>
          <el-table-column label="复核" width="74"><template #default="{row}">{{ row.review ? '需要' : '—' }}</template></el-table-column>
        </el-table>
        <el-button type="primary" size="large" :disabled="busy" @click="apply">确认并应用方案</el-button>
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
.stages button[aria-pressed=true] { background:#164968; color:white; }
section > .el-button { margin-top:18px; }
@media(max-width:560px){header,section{padding:15px}.grid,.features,.stages{grid-template-columns:1fr}}
</style>
