<script setup lang="ts">
import BusinessHeader from './BusinessHeader.vue'
import ProgramChecks from './ProgramChecks.vue'
import ShiftRoster from './ShiftRoster.vue'
import type { Checks, PlannedPaper } from './programChecks'
import RecordFilters from './RecordFilters.vue'
import { matches, useCompactTable } from './listView'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { conferenceLocation, getConferenceId } from '../../router/navigation'
import { resolveConference, type DataAccess } from '../conference'
import http from '../workflowHttp'

interface Slot {
  number:string; title:string; room:string; speaker:string; chair:string; paper:string
  start:string; end:string; audience:string[]; outcome:string; presenter:string; memo:string; revision:number
}
interface Change { number:string; revision:number; summary:string; recipients:string[] }
interface Agenda { slots:Slot[]; changes:Change[]; attendance:string[]; zone:string; archived:boolean; withdrawnSlots?:string[]; checks?:Checks }
const states:Record<string,string> = { PLANNED:'计划中',PRESENTED:'本人报告',SUBSTITUTE:'代讲',ABSENT:'缺席',CANCELLED:'取消' }
const route = useRoute()
const compact = useCompactTable()
const state = ref('')
const key = getConferenceId(route.query)
const id = ref<string>()
const agenda = ref<Agenda>()
const edit = ref<Slot>()
const audience = ref('')
const search = ref('')
const room = ref('')
const day = ref('')
const access = ref<DataAccess>()
const tab = ref(route.query.panel === 'delivery' ? 'delivery' : route.query.panel==='checks' ? 'checks' : 'schedule')
const shiftManager = ref(false)
const busy = ref(false)
const error = ref('')
const slots = computed(() => agenda.value?.slots || [])
const visible = computed(() => slots.value.filter(s =>
  matches(search.value,s.number,s.room,s.title,s.paper,s.speaker,s.presenter,s.chair)
  && (!state.value || s.outcome === state.value) && (!room.value || room.value === s.room) && (!day.value || s.start.startsWith(day.value))))
const withdrawn = computed(() => new Set(agenda.value?.withdrawnSlots || []))
const delivered = computed(() => slots.value.filter(s => !withdrawn.value.has(s.number) && ['PRESENTED','SUBSTITUTE'].includes(s.outcome)))
const exceptions = computed(() => slots.value.filter(s => withdrawn.value.has(s.number) || ['SUBSTITUTE','ABSENT','CANCELLED'].includes(s.outcome)))
const eligible = computed(() => agenda.value?.attendance || [])
const current = (change:Change) => !agenda.value?.changes.some(c => c.number===change.number && c.revision>change.revision)
const message = (e:any) => e.response?.data?.message || e.message || '请求未成功'
function open(row?:Slot) {
  edit.value = row ? {...row} : { number:'',title:'',room:'',speaker:'',chair:'',paper:'',start:'',end:'',
    audience:[],outcome:'PLANNED',presenter:'',memo:'',revision:0 }
  audience.value = edit.value.audience.join(';')
}
function schedule(paper:PlannedPaper) {
  const currentSlot = slots.value.find(s=>s.number===paper.slot)
  open(currentSlot)
  if (!edit.value || !paper.email) return
  edit.value.paper=paper.number
  edit.value.speaker=paper.email
  if (!currentSlot) edit.value.title=paper.title.slice(0,255)
}
async function load() {
  busy.value = true
  error.value = ''
  try {
    agenda.value = undefined
    edit.value = undefined
    const context = await resolveConference(key)
    id.value = context.id
    access.value = context.access
    shiftManager.value = context.shiftManager
    if (!access.value?.programRead) throw new Error('无权查看会议议程')
    if (!access.value.owner && tab.value === 'changes') tab.value = 'schedule'
    agenda.value = (await http.get(`/api/conferences/${id.value}/program`)).data.data
    if (tab.value==='checks' && !agenda.value?.checks) tab.value='schedule'
  } catch(e:any) { error.value = message(e) }
  finally { busy.value = false }
}
async function save() {
  if (!edit.value || busy.value) return
  busy.value = true
  try {
    await http.post(`/api/conferences/${id.value}/program`,{ ...edit.value,
      audience:[...new Set(audience.value.split(/[;；,，\n]/).map(x=>x.trim()).filter(Boolean))] })
    edit.value = undefined
    room.value = day.value = search.value = state.value = ''
    ElMessage.success('已保存。涉及场次变更时，请到变更通知中核对。')
    await load()
  } catch(e:any) { ElMessage.error(message(e)) }
  finally { busy.value = false }
}
async function notify(row:Change) {
  const ok = await ElMessageBox.confirm(row.summary + ' · 发给 ' + row.recipients.join('、'),
    '核对变更与收件人', {confirmButtonText:'确认发送',cancelButtonText:'取消'}).catch(()=>false)
  if (!ok || busy.value) return
  busy.value = true
  try {
    const latest:Agenda = (await http.get(`/api/conferences/${id.value}/program`)).data.data
    agenda.value = latest
    if (!current(row) || latest.archived) throw new Error('会议或场次已更新，请重新核对')
    const body = row.summary.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;')
    const bytes = new TextEncoder().encode(JSON.stringify([row.number,row.revision]))
    const hash = await crypto.subtle.digest('SHA-256',bytes)
    const request = Array.from(new Uint8Array(hash),n=>n.toString(16).padStart(2,'0')).join('')
    const {data} = await http.post('/api/mail/basic-send',{confId:id.value,subject:key+' · 会议议程变更',contentBody:body,
      recipients:row.recipients.map(email=>({name:'Participant',email}))},
      { headers:{'X-Request-Id':request.padEnd(16,'_')},timeout:120000 })
    ElMessage.info(`成功 ${data.data.successCount}，失败 ${data.data.failCount}。请在工具中心核对。`)
  } catch(e:any) { ElMessage.error(message(e)) }
  finally { busy.value = false }
}
function exportRows(name:string, rows:string[][]) {
  const csv = rows.map(row=>row.map(value=> {
    const safe = /^[\s]*[=+@-]/.test(value) ? "'" + value : value
    return '"' + safe.replace(/"/g,'""') + '"'
  }).join(',')).join('\r\n')
  const link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob(['\ufeff'+csv],{ type:'text/csv;charset=utf-8' }))
  link.download = key+'-'+name+'.csv'
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),1000)
}
function reportRows(rows:Slot[]) {
  return [['场次','标题','论文','计划报告人','实际报告人','结果','核对记录','稿件状态'],...rows.map(s=>[s.number,s.title,s.paper,s.speaker,s.presenter,states[s.outcome] || '',s.memo,withdrawn.value.has(s.number)?'已撤稿':''])]
}
onMounted(load)
</script>

<template>
  <main class="business-page program" v-loading="busy">
    <BusinessHeader title="议程与现场" :hint="agenda ? '按会议当地时间显示 · ' + agenda.zone : '安排场次、核对报告和现场结果'"
      :archived="agenda?.archived" :error="error" :busy="busy" @refresh="load">
      <el-button type="primary" v-if="access?.programWrite && agenda && !agenda.archived" @click="open()">新增场次</el-button>
    </BusinessHeader>
    <el-tabs v-if="agenda" v-model="tab">
      <el-tab-pane label="场次与报告" name="schedule">
        <RecordFilters v-model="search" v-model:state="state" :options="states" label="全部结果"
          placeholder="场次、标题、论文编号、报告人或主持人" :count="visible.length" :total="slots.length" @reset="day = room = ''">
          <el-select v-model="day" clearable placeholder="全部日期" style="width:180px"><el-option v-for="d in new Set(slots.map(s=>s.start.slice(0,10)))" :key="d" :value="d" /></el-select>
          <el-select v-model="room" clearable placeholder="全部会场" style="width:200px"><el-option v-for="r in new Set(slots.map(s=>s.room))" :key="r" :value="r" /></el-select>
        </RecordFilters>
        <p>已报告 {{ delivered.length }} / {{ slots.filter(s=>s.outcome!=='CANCELLED' && !withdrawn.has(s.number)).length }} 场（不含已取消及撤稿场次）</p>
        <p v-if="withdrawn.size">已撤稿场次 {{ [...withdrawn].join('、') }}，请核对变更和出版例外。</p>
        <el-table :data="visible" stripe :empty-text="slots.length ? '没有匹配的场次，请调整筛选' : '尚未安排场次'">
          <el-table-column v-if="compact" label="议程与报告" min-width="140">
            <template #default="{row}"><div class="compact-row"><strong>{{ row.number }} · {{ row.title }}</strong>
              <span>{{ row.start.replace('T',' ').slice(0,16) }} 至 {{ row.end.replace('T',' ').slice(0,16) }}</span>
              <span>{{ row.room }} · {{ states[row.outcome] }}</span>
              <span>报告人 · {{ row.presenter || row.speaker }}</span><span>主持人 · {{ row.chair }}</span></div></template>
          </el-table-column>
          <template v-else>
            <el-table-column label="会议当地时间" min-width="165"><template #default="{row}">{{ row.start.replace('T',' ').slice(0,16) }}<br/>至 {{ row.end.replace('T',' ').slice(0,16) }}</template></el-table-column>
            <el-table-column label="场次 / 会场" min-width="150"><template #default="{row}">{{ row.number }} · {{ row.room }}<br/>{{ row.title }}</template></el-table-column>
            <el-table-column label="报告人 / 主持人" min-width="190"><template #default="{row}">{{ row.presenter || row.speaker }}<br/>{{ row.chair }}</template></el-table-column>
            <el-table-column label="实际结果" width="110"><template #default="{row}">{{ states[row.outcome] }}</template></el-table-column>
          </template>
          <el-table-column v-if="access?.programWrite && !agenda.archived" fixed="right" width="115"><template #default="{row}"><el-button link type="primary" @click="open(row)">调整 / 登记</el-button></template></el-table-column>
        </el-table>
      </el-tab-pane>
      <el-tab-pane v-if="agenda.checks && id" label="筹备核对" name="checks">
        <ProgramChecks :checks="agenda.checks" :api="'/api/conferences/'+id+'/program'"
          :editable="!!access?.programWrite && !agenda.archived" :paper-read="!!access?.paperRead"
          @schedule="schedule" @saved="load">
          <el-space wrap>
            <router-link v-if="access?.operations?.includes('VENUE') && agenda.checks.venueRequired"
              :to="conferenceLocation('Operations',key,{kind:'VENUE',fromTask:route.query.fromTask})">核对场地台账</router-link>
            <ShiftRoster v-if="shiftManager" :conference-id="id" :zone="agenda.zone" :archived="agenda.archived" @changed="load" />
          </el-space>
        </ProgramChecks>
      </el-tab-pane>
      <el-tab-pane v-if="access?.owner" label="变更通知" name="changes">
        <p>只通知变更前后登记的报告人、主持人和本场听众。每版仅可发起一次，发送前请核对地址。</p>
        <article v-for="c in agenda.changes" :key="c.number+'-'+c.revision">
          <b>{{ c.number }} · 第 {{ c.revision }} 版</b><p>{{ c.summary }}</p>
          <el-button v-if="!agenda.archived && current(c)" @click="notify(c)">核对并通知 {{ c.recipients.length }} 人</el-button>
        </article>
        <el-empty v-if="!agenda.changes.length" description="暂无变更" />
      </el-tab-pane>
      <el-tab-pane label="证书与出版核对" name="delivery">
        <p>参会候选按有效签到统计，报告候选使用实际报告人。缺席、代讲及取消需由出版负责人复核。导出文件含邮箱，请仅用于本会议。</p>
        <div class="filters">
          <el-button v-if="access?.owner" :disabled="!eligible.length" @click="exportRows('attendance',[['参会邮箱'],...eligible.map(e=>[e])])">参会候选 {{ eligible.length }}</el-button>
          <el-button :disabled="!delivered.length" @click="exportRows('speakers',reportRows(delivered))">报告候选 {{ delivered.length }}</el-button>
          <el-button :disabled="!exceptions.length" @click="exportRows('exceptions',reportRows(exceptions))">出版例外 {{ exceptions.length }}</el-button>
        </div>
      </el-tab-pane>
    </el-tabs>
    <el-drawer :model-value="!!edit" size="min(540px,100vw)" title="场次安排与现场确认" @close="edit=undefined">
      <el-form v-if="edit" label-position="top">
        <el-form-item label="场次编号"><el-input v-model="edit.number" :disabled="edit.revision>0" maxlength="64" /></el-form-item>
        <el-form-item label="标题"><el-input v-model="edit.title" maxlength="255" /></el-form-item>
        <el-form-item label="会场 / 线上会议室">
          <el-select v-if="agenda?.checks?.rooms.length" v-model="edit.room" filterable allow-create default-first-option placeholder="选择已确认会场或输入名称">
            <el-option v-for="r in agenda.checks.rooms" :key="r" :label="r" :value="r" />
          </el-select>
          <el-input v-else v-model="edit.room" />
        </el-form-item>
        <el-form-item :label="'起止时间 · '+agenda?.zone">
          <el-date-picker v-model="edit.start" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="开始" />
          <el-date-picker v-model="edit.end" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="结束" />
        </el-form-item>
        <el-form-item label="论文编号（可选）"><el-input v-model="edit.paper" /></el-form-item>
        <el-form-item label="报告人邮箱"><el-input v-model="edit.speaker" /></el-form-item>
        <el-form-item label="主持人邮箱"><el-input v-model="edit.chair" /></el-form-item>
        <el-form-item label="本场听众邮箱（分号分隔，可选）"><el-input v-model="audience" type="textarea" /></el-form-item>
        <el-form-item label="执行结果"><el-select v-model="edit.outcome"><el-option v-for="(name,k) in states" :key="k" :label="name" :value="k" /></el-select></el-form-item>
        <el-form-item v-if="edit.outcome==='SUBSTITUTE'" label="代讲人邮箱"><el-input v-model="edit.presenter" /></el-form-item>
        <el-form-item label="主持人确认记录或变更原因"><el-input v-model="edit.memo" type="textarea" /></el-form-item>
        <el-button type="primary" :disabled="busy || !edit.start || !edit.end || !edit.number || !edit.title || !edit.room || !edit.speaker || !edit.chair" @click="save">保存场次</el-button>
      </el-form>
    </el-drawer>
  </main>
</template>

<style scoped>
header,.filters{display:flex;gap:14px;align-items:center;justify-content:space-between;flex-wrap:wrap;margin-bottom:20px}
h1{font-size:26px;margin:6px 0}
p,small{color:#506779;line-height:1.7;overflow-wrap:anywhere}
article{background:white;border:1px solid #dbe6ef;border-radius:10px;padding:18px;margin-bottom:12px}
</style>
