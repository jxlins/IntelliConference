<script setup lang="ts" generic="T extends PersonalTask">
import { computed, ref } from 'vue'
import { filters, personalRows, type PersonalTask, type Filter } from './personalWork'

const props = defineProps<{
  tasks: T[]
  now: number
  zone: string
  formatTime: (time?: string) => string
  context: (task: T) => string
}>()
const emit = defineEmits<{ open: [task: T], refresh: [] }>()
const filter = ref<Filter>('all')
const rows = computed(() => personalRows(props.tasks, props.now, props.zone))
const visible = computed(() => rows.value.filter(row => row.tags.includes(filter.value)))
const date = computed(() => new Intl.DateTimeFormat('zh-CN', {
  timeZone: props.zone, month: 'long', day: 'numeric', weekday: 'short',
}).format(props.now))
</script>

<template>
  <section class="personal" aria-label="我的工作">
    <header>
      <div><h2>{{ date }}</h2><span>{{ zone }} · 按会议时间显示</span></div>
      <el-button @click="emit('refresh')">刷新任务</el-button>
    </header>
    <div class="choices" aria-label="筛选我的工作">
      <button v-for="(label,key) in filters" :key="key" :aria-pressed="filter === key"
        type="button" :class="key" @click="filter = key">
        {{ label }} <b>{{ rows.filter(row => row.tags.includes(key)).length }}</b>
      </button>
    </div>
    <p class="legend">今日待办包含已到开始时间且未逾期的本人任务。分类可重叠，全部按任务去重。</p>
    <article v-for="row in visible" :key="row.task.taskId">
      <div class="description">
        <small>{{ context(row.task) }}</small>
        <h3>{{ row.task.taskName }}</h3>
        <p>{{ row.hint }}</p>
        <p v-if="row.returned && row.task.reviewComment" class="reason">退回意见 · {{ row.task.reviewComment }}</p>
      </div>
      <div class="timing">
        <span v-if="row.upcoming">开始 {{ formatTime(row.task.plannedStartTime) }}</span>
        <strong :class="{ late: row.overdue }">
          {{ row.overdue ? '已逾期' : row.dueToday ? '今日截止' : '截止' }} {{ formatTime(row.task.plannedEndTime) }}
        </strong>
      </div>
      <el-button :type="row.waiting || row.upcoming ? 'default' : 'primary'" @click="emit('open',row.task)">
        {{ row.review ? '去审核' : row.waiting || row.upcoming ? '查看详情' : row.returned ? '修改提交' : '去处理' }}
      </el-button>
    </article>
    <el-empty v-if="!visible.length" :description="rows.length ? '当前分类没有事项' : '本会议暂无需要你处理或跟进的事项'">
      <el-button v-if="rows.length" @click="filter = 'all'">查看全部个人事项</el-button>
    </el-empty>
  </section>
</template>

<style scoped>
.personal { background:white; border:1px solid #dde6ef; border-radius:16px; padding:22px; color:#17324d }
header,article,.choices { display:flex; gap:16px; align-items:center }
header { justify-content:space-between }
h2,h3,p { margin:0 }
h2 { font-size:21px; margin-bottom:4px }
h3 { font-size:17px; margin:5px 0; overflow-wrap:anywhere }
header span,small,.timing { color:#61758a; font-size:13px }
.choices { gap:8px; flex-wrap:wrap; padding:20px 0 }
button[aria-pressed] { padding:9px 13px; border-radius:9px; border:1px solid #dbe4ed; background:#fff; color:#354e68; cursor:pointer }
button b { margin-left:5px; font-size:16px }
.overdue b,.late,.reason { color:#b53624 }
button[aria-pressed=true],button[aria-pressed=true] b { color:white; border-color:#175d99; background:#175d99 }
article { padding:18px 0; border-top:1px solid #e4ecf3 }
.legend { color:#61758a; margin-bottom:14px; font-size:13px }
.description { flex:1; min-width:0 }
p { font-size:14px; line-height:1.6; overflow-wrap:anywhere }
.timing { display:grid; gap:6px }
@media(max-width:720px) {
  .personal { padding:14px }
  article { flex-wrap:wrap; justify-content:space-between; gap:10px }
  .description { flex:0 0 100% }
  button[aria-pressed] { padding:7px 9px }
}
</style>
