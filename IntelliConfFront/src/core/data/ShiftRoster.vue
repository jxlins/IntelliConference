<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { matches } from './listView'
import http from '../workflowHttp'
import { positions, states, shiftTime, type Shift } from './shifts'

const props = defineProps<{conferenceId:number|string; zone:string; archived:boolean}>()
const emit = defineEmits<{changed:[]}>()
let changed=false
function afterClose() {
  if (changed) emit('changed')
  changed=false
}
const url = `/api/conferences/${props.conferenceId}/shifts`
const opened = ref(false)
const busy = ref(false)
const problem = ref('')
const rows = ref<Shift[]>([])
const team = ref('')
const venue = ref('')
const history = ref(false)
const keyword = ref('')
const onlyActive = ref(false)
function reset() {
  keyword.value = team.value = venue.value = ''
  onlyActive.value = history.value = false
}
const blank = () => ({username:'',team:'',position:'VOLUNTEER',venue:'',start:'',end:'',instructions:'',replaces:undefined as number|undefined})
const form = ref<ReturnType<typeof blank>>()
const active = (s:Shift) => ['ACTIVE','UPCOMING'].includes(s.state)
const visible = computed(() => rows.value.filter(r => (onlyActive.value ? r.state==='ACTIVE' : history.value || active(r)) &&
  matches(keyword.value,r.username,r.venue,r.team,positions[r.position],r.id) &&
  (!team.value || team.value===r.team) && (!venue.value || venue.value===r.venue)))
async function load() {
  busy.value = true
  problem.value = ''
  try {
    rows.value = (await http.get(url)).data.data
  } catch (e:any) {
    rows.value = []
    form.value = undefined
    problem.value = e.response?.data?.message || '无法读取排班，请核对权限'
  } finally { busy.value = false }
}
function edit(row?:Shift) {
  form.value = row ? {username:row.username || '',team:row.team,position:row.position,venue:row.venue,
    instructions:row.instructions || '',start:row.start.slice(0,16),end:row.end.slice(0,16),replaces:row.id} : blank()
}
async function save() {
  const entry = form.value
  if (!entry || busy.value) return
  if (!entry.username || !entry.team || !entry.venue || !entry.start || !entry.end || !entry.instructions)
    return ElMessage.warning('请完整填写人员、地点、时间和工作说明')
  if (entry.start>=entry.end) return ElMessage.warning('结束时间须晚于开始时间')
  const message = [entry.username,entry.team,entry.venue,positions[entry.position],shiftTime(entry.start)+' 至 '+shiftTime(entry.end),props.zone].join(' · ')
  if (!await ElMessageBox.confirm(message,entry.replaces ? '确认调班并立即撤销原班次' : '确认排班',
    {confirmButtonText:'确认',cancelButtonText:'返回修改'}).then(()=>true,()=>false)) return
  busy.value = true
  try {
    await http.post(url,entry)
    changed=true
    form.value = undefined
    reset()
    ElMessage.success('排班已保存')
    await load()
  } catch (e:any) { ElMessage.error(e.response?.data?.message || e.message || '排班失败') }
  finally { busy.value = false }
}
async function revoke(row:Shift) {
  if (!await ElMessageBox.confirm(row.username+' · '+row.venue+' · '+shiftTime(row.start),'撤销后立即收回班次权限',
    {confirmButtonText:'确认撤销',cancelButtonText:'取消'}).then(()=>true,()=>false)) return
  busy.value = true
  try {
    await http.put(url+'/'+row.id+'/revoke')
    changed=true
    await load()
  } catch (e:any) { ElMessage.error(e.response?.data?.message || '撤销失败，请刷新') }
  finally { busy.value = false }
}
</script>
<template>
  <el-button @click="opened=true; form=undefined; load()">现场排班</el-button>
  <el-drawer v-model="opened" title="现场岗位与志愿者" size="min(720px,100vw)" append-to-body destroy-on-close @closed="afterClose">
    <section v-loading="busy" class="roster">
      <p>时间按 {{ zone }} 填写。人员需已有系统账号，岗位不授予会议管理权限。</p>
      <el-alert v-if="problem" type="warning" :title="problem" :closable="false" />
      <el-form v-if="form" label-position="top" @submit.prevent>
        <strong>{{ form.replaces ? '调整班次 #'+form.replaces : '新增班次' }}</strong>
        <div class="grid">
          <el-form-item label="系统用户名"><el-input v-model.trim="form.username" maxlength="256" /></el-form-item>
          <el-form-item label="岗位"><el-select v-model="form.position">
            <el-option v-for="(name,code) in positions" :key="code" :value="code" :label="name" />
          </el-select></el-form-item>
          <el-form-item label="工作组"><el-input v-model.trim="form.team" maxlength="80" /></el-form-item>
          <el-form-item label="会场或服务点"><el-input v-model.trim="form.venue" maxlength="120" /></el-form-item>
          <el-form-item label="开始"><el-input type="datetime-local" v-model="form.start" /></el-form-item>
          <el-form-item label="结束"><el-input type="datetime-local" v-model="form.end" /></el-form-item>
        </div>
        <el-form-item label="工作说明（仅在值班期间向该人员显示）">
          <el-input type="textarea" v-model.trim="form.instructions" maxlength="1500" :rows="4" show-word-limit />
        </el-form-item>
        <el-button type="primary" @click="save">保存排班</el-button>
        <el-button @click="form=undefined">取消</el-button>
      </el-form>
      <template v-else>
        <div class="bar">
          <el-button v-if="!archived && !problem" type="primary" @click="edit()">新增班次</el-button>
          <el-button @click="load">刷新</el-button>
          <el-checkbox v-model="onlyActive">仅值班中</el-checkbox>
          <el-checkbox v-model="history" :disabled="onlyActive">含已结束和撤销</el-checkbox>
        </div>
        <div class="grid">
          <el-input v-model="keyword" clearable placeholder="查找账号、岗位、场地或班次号" />
          <el-select v-model="team" clearable placeholder="全部工作组"><el-option v-for="x in new Set(rows.map(r=>r.team))" :key="x" :value="x" /></el-select>
          <el-select v-model="venue" clearable placeholder="全部会场"><el-option v-for="x in new Set(rows.map(r=>r.venue))" :key="x" :value="x" /></el-select>
        </div>
        <div v-if="!problem" class="bar"><strong>符合条件 {{ visible.length }} 班</strong><el-button link @click="reset">重置筛选</el-button></div>
        <el-empty v-if="!problem && !visible.length" description="暂无匹配班次" />
        <article v-for="row in visible" :key="row.id">
          <el-tag>{{ states[row.state] }}</el-tag>
          <strong> #{{ row.id }} · {{ row.username }} · {{ positions[row.position] }}</strong>
          <p>{{ row.team }} · {{ row.venue }} · {{ shiftTime(row.start) }} 至 {{ shiftTime(row.end) }}</p>
          <p class="note">{{ row.instructions }}</p>
          <p v-if="row.replaces">接替班次 #{{ row.replaces }}</p>
          <template v-if="!archived && active(row)">
            <el-button size="small" @click="edit(row)">调班</el-button>
            <el-button size="small" type="danger" plain @click="revoke(row)">撤销</el-button>
          </template>
        </article>
      </template>
    </section>
  </el-drawer>
</template>
<style scoped>
.roster { color:#193955; overflow-wrap:anywhere }
.grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(232px,100%),1fr)); gap:8px 16px; margin:15px 0 }
.bar { display:flex; align-items:center; flex-wrap:wrap; gap:12px }
article { border-top:1px solid #d8e3ed; padding:16px 0 }
p { line-height:1.6; color:#536d85 }
.note { white-space:pre-wrap; color:#193955 }
.roster :deep(.el-button), .roster :deep(.el-checkbox) { min-height:44px }
.roster :deep(input), .roster :deep(textarea) { font-size:16px }
</style>
