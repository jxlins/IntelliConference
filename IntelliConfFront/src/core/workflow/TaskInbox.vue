<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Bell } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'

interface Notice { key:string; kind:string; title:string; time:number; taskId:number; read:boolean }
const props = defineProps<{ conferenceId:number; zone:string }>()
const emit = defineEmits<{ open:[taskId:number,kind:string] }>()
const labels:Record<string,string> = {
  ASSIGN:'新任务', TRANSFER:'任务转交给你', RELEASED:'任务已转出', WORK:'协作待办', REMIND:'管理人员催办',
  REVIEW:'待你审核', RETURNED:'退回修改', APPROVED:'审核通过', DELIVERY:'上游成果待签收',
  DUE:'24 小时内到期', OVERDUE:'已逾期', ERROR:'任务异常', TOOL_ERROR:'工具执行异常',
  MAIL_ERROR:'邮件发送异常', TOOL_PENDING_APPROVAL:'工具申请待审', TOOL_APPROVED:'工具申请已批准',
  TOOL_REJECTED:'工具申请被拒绝', RECEIPT:'下游已签收', WORK_DONE:'协作者已提交结果',
}
const errors = ['ERROR','TOOL_ERROR','MAIL_ERROR','OVERDUE','RETURNED','TOOL_REJECTED']
const endpoint = '/api/conferences/' + props.conferenceId + '/inbox'
const items = ref<Notice[]>([])
const unread = computed(() => items.value.filter(row => !row.read))
const filter = ref('all')
const visible = computed(() => filter.value === 'unread' ? unread.value : filter.value === 'errors'
  ? items.value.filter(row => errors.includes(row.kind)) : items.value)
const drawer = ref(false)
const busy = ref(false)
const problem = ref('')
const date = computed(() => new Intl.DateTimeFormat('zh-CN', {timeZone:props.zone, dateStyle:'short',timeStyle:'short'}))
let timer:ReturnType<typeof setInterval>
let active = true
let version = 0
async function refresh() {
  const id = ++version
  try {
    const {data} = await http.get(endpoint)
    if (!active || id !== version) return
    if (!Array.isArray(data.data)) throw new Error('消息格式异常')
    items.value = data.data
    problem.value = ''
  } catch {
    if (!active || id !== version) return
    items.value = []
    problem.value = '消息暂不可用，请刷新或核对会议权限'
  }
}
async function mark(rows:Notice[], open?:Notice) {
  if (busy.value) return
  busy.value = true
  ++version
  try {
    await http.put(endpoint+'/read', rows.map(row => row.key))
    if (!active) return
    const keys = new Set(rows.map(row => row.key))
    items.value.forEach(row => { if (keys.has(row.key)) row.read = true })
    if (open) {
      drawer.value = false
      emit('open',open.taskId,open.kind)
    }
  } catch {
    ElMessage.warning('消息状态已变化或无法更新，请重新核对')
    await refresh()
  } finally { busy.value = false }
}
function poll() { if (!document.hidden && !busy.value) void refresh() }
onMounted(() => {
  void refresh()
  timer = setInterval(poll,60000)
  document.addEventListener('visibilitychange',poll)
})
onBeforeUnmount(() => {
  active = false
  clearInterval(timer)
  document.removeEventListener('visibilitychange',poll)
})
defineExpose({refresh})
</script>

<template>
  <el-button :icon="Bell" aria-label="站内消息" @click="drawer=true; refresh()">
    消息<span v-if="unread.length" class="count">{{ unread.length }}</span><span v-else-if="problem"> · !</span>
  </el-button>
  <el-drawer v-model="drawer" append-to-body size="min(480px,100vw)" title="本会议消息">
    <section class="inbox">
      <div class="bar">
        <el-radio-group v-model="filter" size="small">
          <el-radio-button value="all">全部</el-radio-button>
          <el-radio-button value="unread">未读 {{ unread.length }}</el-radio-button>
          <el-radio-button value="errors">异常与逾期</el-radio-button>
        </el-radio-group>
        <el-button link :disabled="busy" @click="refresh">刷新</el-button>
      </div>
      <div class="bar">
        <small>按会议时区显示 · {{ zone }}</small>
        <el-button link type="primary" :disabled="busy || !unread.length" @click="mark(unread)">全部已读</el-button>
      </div>
      <el-alert v-if="problem" :title="problem" type="warning" :closable="false" />
      <el-empty v-else-if="!visible.length" description="暂无此类消息" />
      <article v-for="row in visible" :key="row.key" :class="{new:!row.read}">
        <div class="bar">
          <strong :class="{alert:errors.includes(row.kind)}">{{ labels[row.kind] || row.kind }}</strong>
          <small v-if="row.time">{{ date.format(row.time) }}</small>
        </div>
        <p>{{ row.title }}</p>
        <el-button v-if="row.taskId || row.kind==='WORK'" link type="primary" :disabled="busy" @click="mark([row],row)">
          {{ row.kind==='WORK' ? '查看协作' : row.kind==='MAIL_ERROR' ? '查看邮件计划' : '查看任务' }}
        </el-button>
        <el-button v-if="!row.read" link :disabled="busy" @click="mark([row])">标为已读</el-button>
      </article>
    </section>
  </el-drawer>
</template>

<style scoped>
.count { background:#b32635; color:white; border-radius:12px; padding:2px 6px; margin-left:6px; font-size:12px }
.bar { display:flex; align-items:center; justify-content:space-between; gap:8px; flex-wrap:wrap; margin-bottom:8px }
article { border-top:1px solid #e2e8f0; padding:14px; color:#274665 }
.new { background:#f0f7ff; border-left:3px solid #2470b7 }
.alert { color:#a72d28 }
small { color:#617389 }
p { margin:8px 0; overflow-wrap:anywhere }
</style>
