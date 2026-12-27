<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../workflowHttp'
import { positions, shiftTime, waitingForShift, transportFailure, type Shift } from './shifts'

interface EventRow {
  id:number; source:number; kind:string; subject:string; note:string; state:string; target?:number
  created:string; claimedBy?:number; finishedBy?:number; result?:string
}
interface Slot { number:string; title:string; start:string; end:string; outcome:string; revision:number; started:boolean }
interface Board { events:EventRow[]; slots:Slot[]; targets:Pick<Shift,'id'|'position'|'start'|'end'>[]
  moves?:{number:string;fromRoom:string;fromStart:string;toRoom:string;toStart:string;toEnd:string}[] }
const props = defineProps<{ shift:Shift; unverified:boolean }>()
const emit = defineEmits<{verify:[]}>()
const url = `/api/conferences/${props.shift.conferenceId}/shifts/${props.shift.id}/field`
const supervisor = props.shift.position === 'SUPERVISOR'
const canReport = supervisor || props.shift.position === 'ROOM'
const labels:Record<string,string> = { CHECK_IN:'接待签到', CHECK:'设备正常', FAULT:'设备故障', ISSUE:'异常上报', HANDOFF:'交班',
  PRESENTED:'已报告', ABSENT:'缺席', ACK:'签收交班', CLAIM:'接手异常', RESOLVE:'解决异常', PLANNED:'待确认', SUBSTITUTE:'代讲' }
const states:Record<string,string> = { OK:'正常',OPEN:'待处理',HANDLING:'处理中',RESOLVED:'已解决',
  RECEIVED:'已签收',PENDING:'待签收',EXPIRED:'接班已失效',CONFIRMED:'已登记' }
const open = ref(false)
const board = ref<Board>()
const problem = ref('')
const busy = ref(false)
const sending = ref(false)
const urgentOnly = ref(false)
const draft = ref<{kind:string;subject:string;note:string;target?:number;event?:number;revision?:number;requestId:string;email?:string}>()
const attendance = computed(()=>draft.value?.kind==='CHECK_IN')
const displaySubject = computed(()=>attendance.value ? '签到 '+draft.value?.requestId.slice(0,8) : draft.value?.subject)
const urgent = (row:EventRow) => waitingForShift(row,props.shift.id)
const count = computed(() => board.value?.events.filter(urgent).length || 0)
const events = computed(() => (board.value?.events || []).filter(e=>!urgentOnly.value || urgent(e))
  .sort((a,b)=>Number(urgent(b))-Number(urgent(a))))
const area = ref<'records'|'reports'>('records')
const lastRead = ref('')
const notice = ref('')
const uncertain = ref(false)
const confirming = ref(false)
const pendingSlots = computed(() => board.value?.slots.filter(slot=>slot.started && slot.outcome==='PLANNED').length || 0)
const subjectPrompt:Record<string,string> = {
  CHECK:'检查了哪台设备？', FAULT:'哪台设备有故障？', ISSUE:'发生了什么？', HANDOFF:'要交接什么？',
}
const notePrompt:Record<string,string> = {
  CHECK:'记录检查位置、项目和结果', FAULT:'写明故障表现、影响范围和需要的协助',
  ISSUE:'写明位置、影响和已采取的措施', HANDOFF:'记录已完成事项、待办和注意事项',
  ACK:'确认已接收的内容和下一步安排', RESOLVE:'填写处理过程和恢复情况',
  PRESENTED:'填写主持人确认报告已完成的依据', ABSENT:'填写主持人确认缺席的依据',
}
const slot = computed(() => board.value?.slots.find(row => row.number === draft.value?.subject))
const target = computed(() => board.value?.targets.find(row => row.id === draft.value?.target))
const blocked = computed(() => {
  const form = draft.value
  if (!form || !board.value) return ''
  if (form.event != null) {
    const row = board.value.events.find(item=>item.id === form.event)
    const required:Record<string,string> = { ACK:'PENDING',CLAIM:'OPEN',RESOLVE:'HANDLING' }
    if (!row || required[form.kind] !== row.state || (form.kind==='ACK' && !urgent(row)))
      return '该记录已更新，请返回查看最新状态'
  }
  if (form.revision != null && (!slot.value?.started || slot.value.outcome!=='PLANNED' || form.revision!==slot.value.revision))
    return '场次已变更，请返回核对议程'
  if (form.kind==='HANDOFF' && !target.value) return '请选择有效的接班班次'
  if (attendance.value && !form.subject.trim()) return '请填写报名姓名'
  if ((attendance.value || form.kind==='SUBSTITUTE') && !/^[^@\s]+@[^@\s]+$/.test(form.email || '')) return '请核对邮箱'
  if (!form.event && !form.subject.trim()) return '请填写事项或设备'
  if (form.kind!=='CLAIM' && !form.note.trim()) return '请填写办理说明'
  return ''
})
function usable() {
  return open.value && !props.unverified && !document.hidden && props.shift.state==='ACTIVE' && Date.now()<props.shift.endsAt
}
function resetDraft() {
  draft.value=undefined
  uncertain.value=false
  confirming.value=false
}
async function leave(done?:()=>void) {
  if (sending.value) return
  if (draft.value && (draft.value.note || draft.value.subject || draft.value.target || draft.value.email)) {
    const ok = await ElMessageBox.confirm('这次填写的内容不会保留。','放弃本次填写？',
      {confirmButtonText:'放弃填写',cancelButtonText:'继续填写'}).catch(()=>false)
    if (!ok) return
  }
  resetDraft()
  done?.()
}
function changeArea(next:'records'|'reports') {
  area.value=next
  urgentOnly.value=false
}
function focusSheet() {
  nextTick(() => document.querySelector('.field .sheet')?.scrollIntoView({block:'start'}))
}
watch(() => props.unverified, value => {
  if (!open.value) return
  if (value) {
    ++version
    busy.value=false
    board.value=undefined
  } else void refresh()
})
let version = 0
let timer: ReturnType<typeof setInterval>
async function refresh() {
  if (!usable()) return
  const ticket=++version
  busy.value=true
  try {
    const { data } = await http.get(url)
    if (ticket!==version) return
    if (!usable()) return
    if (!Array.isArray(data.data?.events) || !Array.isArray(data.data?.slots) || !Array.isArray(data.data?.targets)) throw new Error('无法读取现场数据')
    board.value=data.data
    lastRead.value=new Date().toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'})
    problem.value=''
  } catch (e:any) {
    if (ticket!==version) return
    board.value=undefined
    if (!transportFailure(e)) resetDraft()
    problem.value=transportFailure(e) ? '连接中断，请恢复网络后刷新。不会自动提交。' : e.response?.data?.message || e.message || '请刷新班次'
  } finally { if (ticket===version) busy.value=false }
}
function stop() {
  ++version
  clearInterval(timer)
  board.value=undefined
  resetDraft()
  problem.value=''
  notice.value=''
  lastRead.value=''
}
watch(open, value=>{
  stop()
  if (!value) return
  changeArea(canReport && !supervisor ? 'reports' : 'records')
  void refresh()
  timer=setInterval(()=>{ if (!sending.value && !busy.value) void refresh() },20000)
})
onBeforeUnmount(stop)
function start(kind:string,subject='',event?:number,revision?:number) {
  const requestId=Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,'0')).join('')
  notice.value=''
  draft.value={ kind,subject,event,revision,note:kind==='CHECK_IN'?'已核验姓名与邮箱':'',requestId }
  focusSheet()
}
async function submit() {
  const form=draft.value
  if (!form || !usable() || sending.value || busy.value || !board.value || blocked.value) return
  if ((form.revision!=null || form.kind==='HANDOFF' || attendance.value) && !confirming.value) {
    confirming.value=true
    focusSheet()
    return
  }
  sending.value=true
  try {
    if (form.event) await http.post(url+'/'+form.event,{action:form.kind,note:form.note})
    else await http.post(url,form)
    if (!usable()) return
    notice.value = labels[form.kind] + '已登记 · ' + displaySubject.value
    resetDraft()
    changeArea('records')
    await refresh()
  } catch (e:any) {
    if (!usable()) return
    confirming.value=false
    uncertain.value=true
    ElMessage.warning(transportFailure(e) ? '未收到提交结果，请先核对记录' : e.response?.data?.message || e.message || '提交失败')
    await refresh()
  } finally { sending.value=false }
}
</script>

<template>
  <el-button v-if="!unverified" class="enter" type="primary" size="large" @click="open=true">进入现场工作</el-button>
  <el-drawer v-model="open" :before-close="leave" class="onsite-drawer" title="现场工作" size="min(560px, 100vw)" append-to-body destroy-on-close>
    <main class="field">
      <el-alert v-if="unverified" type="warning" title="正在等待班次核验，请检查网络" :closable="false">
        <el-button @click="emit('verify')">刷新班次</el-button>
      </el-alert>
      <template v-else>
      <header>
        <small>{{ shift.conference }} · 班次 #{{ shift.id }}</small>
        <h2>{{ shift.venue }} · {{ positions[shift.position] }}</h2>
        <div>{{ shift.team }} · {{ shiftTime(shift.end) }} 结束 · {{ shift.zone }}</div>
        <details v-if="shift.instructions"><summary>查看岗位说明</summary><p>{{ shift.instructions }}</p></details>
      </header>
      <div class="line">
        <strong>{{ supervisor ? '本会场' : '本班次' }} · {{ count }} 项待跟进</strong>
        <small v-if="board">上次更新 {{ lastRead }}</small>
        <el-button text type="primary" :disabled="sending" :loading="busy" @click="refresh">刷新</el-button>
      </div>
      <el-alert v-if="problem" type="warning" :title="problem" :closable="false" />
      <el-alert v-if="notice" type="success" :title="notice" @close="notice=''" />
      <template v-if="board">
        <details v-if="board.moves?.length" class="moves" open>
          <summary>场次变更 · {{ board.moves.length }} 项</summary>
          <p v-for="move in board.moves" :key="move.number">
            {{ move.number }} · 原 {{ move.fromRoom }} {{ shiftTime(move.fromStart) }}<br>
            <strong>现 {{ move.toRoom }} {{ shiftTime(move.toStart) }} 至 {{ shiftTime(move.toEnd) }}</strong>
          </p>
        </details>
        <div v-if="uncertain && draft" class="recheck" role="alert">
          <strong>请核对最新记录，再决定是否重试</strong>
          <p v-for="item in board.events.filter(item => item.id===draft?.event || (item.source===shift.id && item.subject===displaySubject)).slice(0,3)" :key="item.id">
            {{ shiftTime(item.created) }} · {{ item.subject }} · {{ states[item.state] }} · {{ item.note }}
          </p>
          <p>如已登记，请返回记录。原表单保留在本页。</p>
        </div>
        <section v-if="draft && confirming" class="sheet">
          <h3>{{ attendance ? '核对签到信息' : draft.kind==='HANDOFF' ? '核对接班信息' : '核对报告结果' }}</h3>
          <strong>{{ draft.subject }} · {{ labels[draft.kind] }}</strong>
          <p v-if="draft.email">{{ draft.email }}</p>
          <p v-if="draft.kind==='HANDOFF' && target">
            {{ shift.venue }} · {{ shift.team }} · #{{ target.id }} {{ positions[target.position] }}<br>
            {{ shiftTime(target.start) }} 至 {{ shiftTime(target.end) }}
          </p>
          <p v-else-if="draft.revision!=null">{{ slot?.title }} · 本次登记将更新正式议程。</p>
          <p>{{ draft.note }}</p>
          <p v-if="blocked" role="alert">{{ blocked }}</p>
          <div class="grid">
            <el-button :disabled="sending" @click="confirming=false">返回修改</el-button>
            <el-button type="primary" :loading="sending" :disabled="!!blocked || busy" @click="submit">
              {{ draft.kind==='HANDOFF' ? '确认交班' : '确认登记' }}
            </el-button>
          </div>
        </section>
        <el-form v-else-if="draft" label-position="top" :disabled="sending" class="sheet" @submit.prevent>
          <h3>{{ labels[draft.kind] }}</h3>
          <p v-if="draft.event || draft.revision!=null">{{ draft.subject }} {{ draft.revision!=null ? slot?.title : '' }}</p>
          <el-form-item v-else-if="attendance" label="报名姓名">
            <el-input v-model.trim="draft.subject" maxlength="100" placeholder="与报名姓名一致" autocomplete="off" />
          </el-form-item>
          <el-form-item v-else :label="subjectPrompt[draft.kind] || '事项或设备'">
            <el-input v-model.trim="draft.subject" maxlength="160" placeholder="简要填写事项名称" />
          </el-form-item>
          <el-form-item v-if="draft.kind==='HANDOFF'" label="同会场、同工作组的接班班次">
            <el-select v-model="draft.target" placeholder="选择班次">
              <el-option v-for="t in board.targets" :key="t.id" :value="t.id"
                :label="'#'+t.id+' · '+positions[t.position]+' · '+shiftTime(t.start)+' 至 '+shiftTime(t.end)" />
            </el-select>
            <small v-if="target">{{ positions[target.position] }} · {{ shiftTime(target.start) }} 至 {{ shiftTime(target.end) }}</small>
            <small v-if="!board.targets.length">暂无符合条件的接班班次，请联系排班人员。</small>
          </el-form-item>
          <el-form-item v-if="attendance || draft.kind==='SUBSTITUTE'" :label="attendance?'报名邮箱':'实际代讲人邮箱'">
            <el-input v-model.trim="draft.email" type="email" maxlength="150" autocomplete="off" placeholder="核对邮箱" />
          </el-form-item>
          <el-form-item v-if="draft.kind!=='CLAIM' && !attendance" :label="draft.revision!=null ? '主持人确认依据' : '办理说明'">
            <el-input type="textarea" v-model.trim="draft.note" :rows="4" maxlength="500" show-word-limit :placeholder="notePrompt[draft.kind]" />
          </el-form-item>
          <small>请勿填写私人联系方式、密码等敏感内容。切到后台或离开页面会清除表单。</small>
          <p v-if="blocked" role="status">{{ blocked }}</p>
          <div class="grid">
            <el-button :disabled="sending" @click="leave()">返回记录</el-button>
            <el-button type="primary" :loading="sending" :disabled="!!blocked || busy" @click="submit">
              {{ draft.revision!=null || draft.kind==='HANDOFF' || attendance ? '下一步核对' : uncertain ? '核对后重试' : '确认提交' }}
            </el-button>
          </div>
        </el-form>
        <template v-else>
          <el-button v-if="shift.position==='RECEPTION'" type="primary" @click="start('CHECK_IN')">接待签到</el-button>
          <div class="grid">
            <el-button @click="start('CHECK')">设备正常</el-button>
            <el-button type="warning" plain @click="start('FAULT')">设备故障</el-button>
            <el-button type="danger" plain @click="start('ISSUE')">异常上报</el-button>
            <el-button @click="start('HANDOFF')">填写交班</el-button>
          </div>
          <div v-if="canReport" class="grid tabs">
            <button :aria-pressed="area==='reports'" @click="changeArea('reports')">报告待确认 · {{ pendingSlots }}</button>
            <button :aria-pressed="area==='records'" @click="changeArea('records')">记录与交班 · {{ count }}</button>
          </div>
          <section v-if="canReport && area==='reports'">
            <p>开场后按主持人确认的结果登记。代讲请核对实际报告人邮箱，纠错请联系议程管理员。</p>
            <p v-if="!board.slots.length">本班次暂无匹配场次，请核对会场名称。</p>
            <article v-for="slot in board.slots" :key="slot.number">
              <small>{{ shiftTime(slot.start) }} · {{ slot.number }} · {{ labels[slot.outcome] }}</small>
              <h4>{{ slot.title }}</h4>
              <p v-if="!slot.started && slot.outcome==='PLANNED'">尚未开场</p>
              <div v-if="slot.started && slot.outcome==='PLANNED'" class="grid">
                <el-button type="primary" @click="start('PRESENTED',slot.number,undefined,slot.revision)">已报告</el-button>
                <el-button @click="start('ABSENT',slot.number,undefined,slot.revision)">缺席</el-button>
                <el-button @click="start('SUBSTITUTE',slot.number,undefined,slot.revision)">代讲</el-button>
              </div>
            </article>
          </section>
          <section v-else>
          <div class="line"><h3>执行记录</h3><el-checkbox v-model="urgentOnly">仅待跟进</el-checkbox></div>
          <p v-if="!events.length">{{ urgentOnly ? '暂无待跟进的记录' : '本班次暂无执行记录' }}</p>
          <article v-for="row in events" :key="row.id" :class="{priority:urgent(row)}">
            <div class="line"><strong>{{ labels[row.kind] }} · #{{ row.id }}</strong>
              <el-tag :type="urgent(row)?'warning':row.state==='EXPIRED'?'danger':row.state==='PENDING'?'info':'success'">{{ states[row.state] }}</el-tag></div>
            <small>{{ shiftTime(row.created) }} · 班次 #{{ row.source }}<span v-if="row.target"> → #{{ row.target }}</span></small>
            <h4>{{ row.subject }}</h4>
            <p>{{ row.note }}</p>
            <p v-if="row.claimedBy">班次 #{{ row.claimedBy }} 已接手</p>
            <p v-if="row.result">班次 #{{ row.finishedBy }} · {{ row.result }}</p>
            <el-button v-if="supervisor && row.state==='OPEN'" @click="start('CLAIM',row.subject,row.id)">接手异常</el-button>
            <el-button v-if="supervisor && row.state==='HANDLING'" type="primary" @click="start('RESOLVE',row.subject,row.id)">登记处理结果</el-button>
            <el-button v-if="urgent(row) && row.state==='PENDING'" type="primary" @click="start('ACK',row.subject,row.id)">签收交班</el-button>
          </article>
          </section>
        </template>
      </template>
      </template>
    </main>
  </el-drawer>
</template>

<style scoped>
.enter { margin:14px 0 0; width:100% }
.field { color:#193955; line-height:1.55; overflow-wrap:anywhere; padding-bottom:env(safe-area-inset-bottom) }
header { background:#173d59; color:white; padding:16px; border-radius:14px; font-size:14px }
header small { color:#cee4f3 }
h2,h3,h4,p { margin:6px 0 }
h2 { font-size:20px }
h3 { font-size:17px }
p { white-space:pre-wrap }
small { color:#56718a }
.line { display:flex; align-items:center; justify-content:space-between; gap:6px; flex-wrap:wrap; margin:10px 0 }
.grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px }
.field :deep(.el-button) { margin:0; min-height:44px }
.field :deep(input),.field :deep(textarea) { font-size:16px }
article,.sheet { padding:14px; border:1px solid #d9e4ec; border-radius:12px; margin:10px 0 }
section { margin-top:20px }
.field { --el-color-primary:#087568 }
.moves { background:#fff5df; color:#734712; padding:12px; margin:10px 0; border-radius:10px }
.moves summary { cursor:pointer; font-weight:600 }
.tabs { margin-top:18px }
.tabs button { border:0; color:#294765; border-radius:9px; background:#edf2f7; font:inherit; font-size:14px; min-height:46px; cursor:pointer }
.tabs [aria-pressed=true] { color:white; background:#087568 }
.priority { border-left:4px solid #b86c12 }
.recheck { padding:12px; border-radius:10px; background:#fff5df; color:#774205 }
.sheet p[role=status] { color:#913b28; font-size:14px }
.sheet .grid { margin-top:14px }
summary { cursor:pointer; padding:10px 0; color:#ffda91 }
:global(.onsite-drawer .el-drawer__header) { margin-bottom:0; color:#193955; font-weight:700 }
:global(.onsite-drawer .el-drawer__body) { padding:14px }
</style>
