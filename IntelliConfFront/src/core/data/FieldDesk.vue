<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../workflowHttp'
import { positions, shiftTime, type Shift } from './shifts'

interface EventRow {
  id:number; source:number; kind:string; subject:string; note:string; state:string; target?:number
  created:string; claimedBy?:number; finishedBy?:number; result?:string
}
interface Slot { number:string; title:string; start:string; end:string; outcome:string; revision:number; started:boolean }
interface Board { events:EventRow[]; slots:Slot[]; targets:Pick<Shift,'id'|'position'|'start'|'end'>[] }
const props = defineProps<{ shift:Shift }>()
const url = `/api/conferences/${props.shift.conferenceId}/shifts/${props.shift.id}/field`
const supervisor = props.shift.position === 'SUPERVISOR'
const canReport = supervisor || props.shift.position === 'ROOM'
const labels:Record<string,string> = { CHECK:'设备正常', FAULT:'设备故障', ISSUE:'异常上报', HANDOFF:'交班',
  PRESENTED:'已报告', ABSENT:'缺席', ACK:'签收交班', CLAIM:'接手异常', RESOLVE:'解决异常', PLANNED:'待确认', SUBSTITUTE:'代讲' }
const states:Record<string,string> = { OK:'正常',OPEN:'待处理',HANDLING:'处理中',RESOLVED:'已解决',
  RECEIVED:'已签收',PENDING:'待签收',EXPIRED:'接班已失效',CONFIRMED:'已登记' }
const open = ref(false)
const board = ref<Board>()
const problem = ref('')
const busy = ref(false)
const sending = ref(false)
const urgentOnly = ref(false)
const draft = ref<{kind:string;subject:string;note:string;target?:number;event?:number;revision?:number;requestId:string}>()
const urgent = (row:EventRow) => ['OPEN','HANDLING'].includes(row.state) ||
  (row.state==='PENDING' && row.target===props.shift.id)
const count = computed(() => board.value?.events.filter(urgent).length || 0)
const events = computed(() => (board.value?.events || []).filter(e=>!urgentOnly.value || urgent(e))
  .sort((a,b)=>Number(urgent(b))-Number(urgent(a))))
let version = 0
let timer: ReturnType<typeof setInterval>
async function refresh() {
  const ticket=++version
  busy.value=true
  try {
    const { data } = await http.get(url)
    if (ticket!==version) return
    board.value=data.data
    problem.value=''
  } catch (e:any) {
    if (ticket!==version) return
    board.value=undefined
    draft.value=undefined
    problem.value=e.response?.data?.message || e.message || '请刷新班次'
  } finally { if (ticket===version) busy.value=false }
}
function stop() {
  ++version
  clearInterval(timer)
  board.value=undefined
  draft.value=undefined
  problem.value=''
}
watch(open, value=>{
  stop()
  if (!value) return
  urgentOnly.value=false
  void refresh()
  timer=setInterval(()=>{ if (!sending.value && !busy.value) void refresh() },20000)
})
onBeforeUnmount(stop)
function start(kind:string,subject='',event?:number,revision?:number) {
  const requestId=Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,'0')).join('')
  draft.value={ kind,subject,event,revision,note:'',requestId }
}
async function submit() {
  const form=draft.value
  if (!form || sending.value) return
  if (!form.event && (!form.subject || (form.kind==='HANDOFF' && !form.target))) return ElMessage.warning('请填写事项并核对接班选择')
  if (!form.note && form.kind!=='CLAIM') return ElMessage.warning('请填写办理说明')
  sending.value=true
  try {
    if (form.revision!=null) {
      const confirmed = await ElMessageBox.confirm(form.subject+' · '+labels[form.kind]+'。本次登记将更新正式议程。','核对报告结果',
        {confirmButtonText:'确认登记',cancelButtonText:'返回'}).then(()=>true,()=>false)
      if (!confirmed || !open.value) return
    }
    if (form.event) await http.post(url+'/'+form.event,{action:form.kind,note:form.note})
    else await http.post(url,form)
    ElMessage.success('已登记')
    draft.value=undefined
    urgentOnly.value=false
    if (open.value) await refresh()
  } catch (e:any) {
    ElMessage.error(e.response?.data?.message || e.message || '请刷新核对记录后再试')
    if (open.value) await refresh()
  } finally { sending.value=false }
}
</script>

<template>
  <el-button class="enter" type="primary" size="large" @click="open=true">进入现场工作</el-button>
  <el-drawer v-model="open" title="现场工作" size="min(560px, 100vw)" append-to-body destroy-on-close>
    <main class="field">
      <header>
        <small>{{ shift.conference }} · 班次 #{{ shift.id }}</small>
        <h2>{{ shift.venue }} · {{ positions[shift.position] }}</h2>
        <div>{{ shift.team }} · {{ shiftTime(shift.end) }} 结束 · {{ shift.zone }}</div>
        <p>{{ shift.instructions }}</p>
      </header>
      <div class="line">
        <strong>{{ supervisor ? '本会场' : '本班次' }} · {{ count }} 项待跟进</strong>
        <el-button text type="primary" :loading="busy" @click="refresh">刷新</el-button>
      </div>
      <el-alert v-if="problem" type="warning" :title="problem" :closable="false" />
      <template v-if="board">
        <el-form v-if="draft" label-position="top" class="sheet" @submit.prevent>
          <h3>{{ labels[draft.kind] }}</h3>
          <p v-if="draft.event || draft.revision!=null">{{ draft.subject }}</p>
          <el-form-item v-else label="事项或设备">
            <el-input v-model.trim="draft.subject" maxlength="160" placeholder="例如：讲台麦克风" />
          </el-form-item>
          <el-form-item v-if="draft.kind==='HANDOFF'" label="同会场、同工作组的接班班次">
            <el-select v-model="draft.target" placeholder="选择班次">
              <el-option v-for="t in board.targets" :key="t.id" :value="t.id"
                :label="'#'+t.id+' · '+positions[t.position]+' · '+shiftTime(t.start)+' 至 '+shiftTime(t.end)" />
            </el-select>
            <small v-if="!board.targets.length">暂无符合条件的接班班次，请联系排班人员。</small>
          </el-form-item>
          <el-form-item v-if="draft.kind!=='CLAIM'" :label="draft.revision!=null ? '主持人确认依据' : '办理说明'">
            <el-input type="textarea" v-model.trim="draft.note" :rows="4" maxlength="500" show-word-limit placeholder="请勿填写私人联系方式、密码等敏感内容" />
          </el-form-item>
          <div class="grid">
            <el-button :disabled="sending" @click="draft=undefined">返回记录</el-button>
            <el-button type="primary" :loading="sending" @click="submit">确认提交</el-button>
          </div>
        </el-form>
        <template v-else>
          <div class="grid">
            <el-button @click="start('CHECK')">设备正常</el-button>
            <el-button type="warning" plain @click="start('FAULT')">设备故障</el-button>
            <el-button type="danger" plain @click="start('ISSUE')">异常上报</el-button>
            <el-button @click="start('HANDOFF')">填写交班</el-button>
          </div>
          <section v-if="canReport">
            <h3>报告确认</h3>
            <p v-if="!board.slots.length">本班次暂无匹配场次，请核对会场名称。</p>
            <article v-for="slot in board.slots" :key="slot.number">
              <small>{{ shiftTime(slot.start) }} · {{ slot.number }} · {{ labels[slot.outcome] }}</small>
              <h4>{{ slot.title }}</h4>
              <div v-if="slot.started && slot.outcome==='PLANNED'" class="grid">
                <el-button type="primary" @click="start('PRESENTED',slot.number,undefined,slot.revision)">已报告</el-button>
                <el-button @click="start('ABSENT',slot.number,undefined,slot.revision)">缺席</el-button>
              </div>
            </article>
          </section>
          <div class="line"><h3>执行记录</h3><el-checkbox v-model="urgentOnly">仅待跟进</el-checkbox></div>
          <p v-if="!events.length">暂无记录</p>
          <article v-for="row in events" :key="row.id">
            <div class="line"><strong>{{ labels[row.kind] }} · #{{ row.id }}</strong>
              <el-tag :type="urgent(row)?'warning':'success'">{{ states[row.state] }}</el-tag></div>
            <small>{{ shiftTime(row.created) }} · 班次 #{{ row.source }}<span v-if="row.target"> → #{{ row.target }}</span></small>
            <h4>{{ row.subject }}</h4>
            <p>{{ row.note }}</p>
            <p v-if="row.claimedBy">班次 #{{ row.claimedBy }} 已接手</p>
            <p v-if="row.result">班次 #{{ row.finishedBy }} · {{ row.result }}</p>
            <el-button v-if="supervisor && row.state==='OPEN'" @click="start('CLAIM',row.subject,row.id)">接手异常</el-button>
            <el-button v-if="supervisor && row.state==='HANDLING'" type="primary" @click="start('RESOLVE',row.subject,row.id)">登记处理结果</el-button>
            <el-button v-if="row.target===shift.id && row.state==='PENDING'" type="primary" @click="start('ACK',row.subject,row.id)">签收交班</el-button>
          </article>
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
</style>
