<script setup lang="ts" generic="T extends PersonalTask">
import { computed, ref } from 'vue'
import { filters, personalRows, type PersonalTask, type Filter } from './personalWork'

const props = defineProps<{
  tasks: T[]
  collaboration?: number
  now: number
  zone: string
  formatTime: (time?: string) => string
  context: (task: T) => string
}>()
const emit = defineEmits<{ open: [task: T], refresh: [], collaborate: [] }>()
const filter = ref<Filter>('all')
const rows = computed(() => personalRows(props.tasks, props.now, props.zone))
const visible = computed(() => rows.value.filter(row => row.tags.includes(filter.value)))
const ready = computed(() => rows.value.filter(row => row.actionable))
const due = computed(() => ready.value.filter(row => row.dueToday && !row.overdue).length)
const late = computed(() => ready.value.filter(row => row.overdue).length)
const blockedLate = computed(() => rows.value.filter(row => !row.actionable && row.overdue).length)
const date = computed(() => new Intl.DateTimeFormat('zh-CN', {
  timeZone: props.zone, month: 'long', day: 'numeric', weekday: 'short',
}).format(props.now))
</script>

<template>
  <section class="personal" aria-label="我的工作">
    <header>
      <div>
        <small>{{ date }} · {{ zone }}</small>
        <h2 v-if="ready.length">现在可处理 {{ ready.length }} 项</h2>
        <h2 v-else>目前没有可直接处理的主任务</h2>
        <p v-if="late || due || blockedLate">
          <b v-if="late" class="late">逾期可处理 {{ late }} 项</b>
          <span v-if="blockedLate">逾期待跟进 {{ blockedLate }} 项</span>
          <b v-if="due">今天还需处理 {{ due }} 项到期任务</b>
        </p>
        <p v-else-if="!ready.length && rows.length">下方列出等待他人处理和还未开始的任务。</p>
      </div>
      <div class="links">
        <el-button @click="emit('collaborate')">协作子任务{{ collaboration == null ? '' : ' · ' + collaboration }}</el-button>
        <el-button @click="emit('refresh')">刷新任务</el-button>
      </div>
    </header>
    <div class="choices" aria-label="筛选我的工作">
      <button v-for="(label,key) in filters" :key="key" :aria-pressed="filter === key"
        type="button" :class="key" @click="filter = key">
        {{ label }} <b>{{ rows.filter(row => row.tags.includes(key)).length }}</b>
      </button>
    </div>
    <p class="legend" aria-live="polite">{{ filters[filter] }} · {{ visible.length }} 项。分类可重叠，日期按会议时区显示。</p>
    <article v-for="(row,index) in visible" :key="row.task.taskId"
      :class="{ first: index === 0 && filter === 'all' && row.actionable }">
      <div class="description">
        <strong v-if="index === 0 && filter === 'all' && row.actionable" class="priority">建议先处理</strong>

        <small>{{ context(row.task) }}</small>
        <h3>{{ row.task.taskName }}</h3>
        <p>{{ row.hint }}</p>
        <p v-if="row.returned && row.task.reviewComment" class="reason">退回意见 · {{ row.task.reviewComment }}</p>
      </div>
      <div class="timing">
        <span v-if="row.upcoming">开始 {{ formatTime(row.task.plannedStartTime) }}</span>
        <strong v-if="row.task.plannedEndTime" :class="{ late: row.overdue }">
          {{ row.overdue ? '已逾期' : row.dueToday ? '今日截止' : '截止' }} {{ formatTime(row.task.plannedEndTime) }}
        </strong>
        <span v-else>未设截止时间</span>
      </div>
      <el-button :type="row.waiting || row.upcoming ? 'default' : 'primary'" @click="emit('open',row.task)">
        {{ row.action }}
      </el-button>
    </article>
    <el-empty v-if="!visible.length" :description="rows.length ? '当前分类没有事项' : '本会议暂无与你相关的主任务'">
      <el-button v-if="rows.length" @click="filter = 'all'">查看全部个人任务</el-button>
    </el-empty>
  </section>
</template>

<style scoped>
.personal { background:white; border:1px solid #dde6ef; border-radius:16px; padding:22px; color:#17324d }
header,article,.choices { display:flex; gap:16px; align-items:center }
header { justify-content:space-between; flex-wrap:wrap }
header p { display:flex; gap:4px 14px; flex-wrap:wrap }
.links { display:flex; flex-wrap:wrap; gap:8px }
.links :deep(.el-button) { margin:0 }
.personal :deep(.el-button),button[aria-pressed] { min-height:44px }
h2,h3,p { margin:0 }
h2 { font-size:21px; margin-bottom:4px }
h3 { font-size:17px; margin:5px 0; overflow-wrap:anywhere }
header span,small,.timing { color:#61758a; font-size:13px }
.choices { gap:8px; flex-wrap:wrap; padding:20px 0 }
button[aria-pressed] { padding:9px 13px; border-radius:9px; border:1px solid #dbe4ed; background:#fff; color:#354e68; cursor:pointer }
button b { margin-left:5px; font-size:16px }
.overdue b,.late,.reason { color:#b53624 }
button[aria-pressed=true],button[aria-pressed=true] b { color:white; border-color:#087568; background:#087568 }
article { padding:18px 0; border-top:1px solid #e4ecf3 }
.legend { color:#61758a; margin-bottom:14px; font-size:13px }
.description { flex:1; min-width:0 }
p { font-size:14px; line-height:1.6; overflow-wrap:anywhere }
.timing { display:grid; gap:6px }
.first { background:linear-gradient(115deg,#102e45,#114c58); border:0; border-radius:14px; color:white; padding:20px; margin-bottom:14px }
.first small,.first .timing { color:#e0eff5 }
.first .priority,.first .late { color:#ffdc96 }
.priority { display:inline-block; margin-right:12px; font-size:14px }
.first .reason { color:#ffd5c0 }
.first :deep(.el-button) { background:#ffda91; border:0; color:#152f46; font-weight:700 }
.first :deep(.el-button:hover) { background:#ffedc5 }
@media(max-width:760px) {
  .personal { padding:14px }
  .first { padding:14px }
  article { flex-wrap:wrap; justify-content:space-between; gap:10px }
  .description { flex:0 0 100% }
  .choices { display:grid; grid-template-columns:repeat(auto-fit,minmax(90px,1fr)); gap:6px; padding:12px 0 }
  button[aria-pressed] { padding:6px 2px }
}
</style>
