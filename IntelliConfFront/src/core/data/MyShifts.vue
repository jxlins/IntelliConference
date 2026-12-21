<script setup lang="ts">
import { ref,onMounted,onBeforeUnmount } from 'vue'
import http from '../workflowHttp'
import FieldDesk from './FieldDesk.vue'
import { positions, states, shiftTime, type Shift } from './shifts'

const shifts = ref<Shift[]>([])
const error = ref(false)
let timer:ReturnType<typeof setTimeout>
let request = 0
function clear() {
  ++request
  clearTimeout(timer)
  shifts.value = []
}
async function load() {
  clearTimeout(timer)
  if (document.hidden) return clear()
  const ticket = ++request
  let delay = 60000
  try {
    const {data} = await http.get('/api/onsite/mine')
    if (ticket !== request) return
    if (!Array.isArray(data.data)) throw new Error()
    shifts.value = data.data
    error.value = false
    const now = Date.now()
    for (const row of shifts.value) {
      const boundary = row.state === 'ACTIVE' ? row.endsAt : row.startsAt
      if (boundary > now) delay = Math.min(delay,boundary-now+100)
    }
  } catch {
    if (ticket !== request) return
    shifts.value = []
    error.value = true
  } finally {
    if (ticket === request) timer = setTimeout(() => {
      shifts.value = shifts.value.filter(row => row.endsAt > Date.now())
      void load()
    }, delay)
  }
}
onMounted(() => {
  void load()
  document.addEventListener('visibilitychange',load)
})
onBeforeUnmount(() => {
  clear()
  document.removeEventListener('visibilitychange',load)
})
</script>
<template>
  <section v-if="shifts.length || error" class="my-shifts">
    <header><h2>我的现场班次</h2><el-button link type="primary" @click="load">刷新班次</el-button></header>
    <el-alert v-if="error" title="班次读取失败，请刷新重试" type="warning" :closable="false" />
    <article v-for="row in shifts" :key="row.id">
      <el-tag :type="row.state==='ACTIVE'?'success':'info'">{{ states[row.state] }}</el-tag>
      <strong>{{ row.conference }} · {{ row.venue }} · {{ row.team }} · {{ positions[row.position] }}</strong>
      <p>{{ shiftTime(row.start) }} 至 {{ shiftTime(row.end) }}（{{ row.zone }}）</p>
      <div v-if="row.state==='ACTIVE'">{{ row.instructions }}</div>
      <small v-else>班次开始后显示工作说明</small>
      <FieldDesk v-if="row.state==='ACTIVE'" :shift="row" />
    </article>
  </section>
</template>
<style scoped>
.my-shifts { margin:0 0 24px; padding:20px; background:white; border:1px solid #d4e2ee; border-radius:14px; color:#193955 }
header { display:flex; justify-content:space-between; align-items:center }
h2 { margin:0; font-size:19px }
article { margin-top:14px; padding-top:14px; border-top:1px solid #dfe9f2; overflow-wrap:anywhere }
strong { margin-left:10px }
p,small { color:#516981; font-size:14px }
article div { white-space:pre-wrap; line-height:1.6 }
</style>
