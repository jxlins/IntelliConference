<script setup lang="ts">
import { computed,ref,onMounted,onBeforeUnmount } from 'vue'
import http from '../workflowHttp'
import FieldDesk from './FieldDesk.vue'
import { positions, states, shiftTime, visibleShifts, transportFailure, remaining, type Shift } from './shifts'

const shifts = ref<Shift[]>([])
const error = ref(false)
const now = ref(Date.now())
const rows = computed(() => visibleShifts(shifts.value, now.value))
const activeCount = computed(() => rows.value.filter(row => row.state === 'ACTIVE').length)
let clock:ReturnType<typeof setInterval>
let expiry:ReturnType<typeof setTimeout>
function checkExpiry() {
  clearTimeout(expiry)
  now.value = Date.now()
  shifts.value = visibleShifts(shifts.value, now.value)
  const next = Math.min(...shifts.value.map(row => row.endsAt))
  if (Number.isFinite(next)) expiry = setTimeout(checkExpiry, Math.min(2147483647, next - now.value + 1))
}
let timer:ReturnType<typeof setTimeout>
let request = 0
function clear() {
  ++request
  clearTimeout(expiry)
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
    checkExpiry()
    error.value = false
    const now = Date.now()
    for (const row of shifts.value) {
      const boundary = row.state === 'ACTIVE' ? row.endsAt : row.startsAt
      if (boundary > now) delay = Math.min(delay,boundary-now+100)
    }
  } catch (e:any) {
    if (ticket !== request) return
    if (!transportFailure(e)) shifts.value = []
    error.value = true
    delay = 15000
  } finally {
    if (ticket === request) timer = setTimeout(() => {
      shifts.value = shifts.value.filter(row => row.endsAt > Date.now())
      void load()
    }, delay)
  }
}
onMounted(() => {
  void load()
  clock = setInterval(() => { now.value = Date.now() }, 15000)
  window.addEventListener('online',load)
  document.addEventListener('visibilitychange',load)
})
onBeforeUnmount(() => {
  clear()
  clearInterval(clock)
  window.removeEventListener('online',load)
  document.removeEventListener('visibilitychange',load)
})
</script>
<template>
  <section v-if="rows.length || error" class="my-shifts">
    <header><h2>我的现场班次 <small v-if="!error">{{ activeCount }} 班进行中</small></h2>
      <el-button link type="primary" @click="load">刷新班次</el-button>
    </header>
    <el-alert v-if="error" title="暂时无法核实班次，恢复网络后请刷新。" type="warning" :closable="false" />
    <div class="cards">
      <article v-for="row in rows" :key="row.conferenceId + '-' + row.id + '-' + row.position" :class="{active:row.state==='ACTIVE'}">
        <template v-if="!error">
          <div class="status">{{ states[row.state] }} · {{ row.conference }}</div>
          <h3>{{ row.venue }} · {{ positions[row.position] }}</h3>
          <p>{{ row.team }} · {{ row.zone }}</p>
          <p>{{ shiftTime(row.start) }} 至 {{ shiftTime(row.end) }}</p>
          <strong v-if="remaining(row.state==='ACTIVE' ? row.endsAt : row.startsAt,now)">
            距{{ row.state==='ACTIVE' ? '交班' : '开始' }} {{ remaining(row.state==='ACTIVE' ? row.endsAt : row.startsAt,now) }}
          </strong>
          <p v-if="row.state==='ACTIVE'" class="instructions">{{ row.instructions }}</p>
          <p v-else>班次开始后可查看工作说明并进入现场。</p>
        </template>
        <FieldDesk v-if="row.state==='ACTIVE'" :shift="row" :unverified="error" @verify="load" />
      </article>
    </div>
  </section>
</template>
<style scoped>
.my-shifts { margin-bottom:24px; color:#193955 }
header { display:flex; justify-content:space-between; align-items:center; gap:8px; flex-wrap:wrap }
h2,h3 { margin:6px 0; font-size:20px }
small { font-size:13px; color:#087568 }
.cards { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,320px),1fr)); gap:14px; margin-top:8px }
article { background:white; padding:18px; border:1px solid #dce6ee; border-radius:16px; overflow-wrap:anywhere }
.active { background:linear-gradient(115deg,#102e45,#114c58); color:white; border:0 }
.status { font-weight:600; font-size:14px }
.active .status,.active strong { color:#ffda91 }
p { margin:6px 0; font-size:14px; line-height:1.6 }
.instructions { white-space:pre-wrap; border-top:1px solid #ffffff40; margin-top:12px; padding-top:10px }
.my-shifts :deep(.el-button) { min-height:44px }
.active :deep(.enter) { background:#ffda91; color:#18354a; border:0; font-weight:600 }
</style>
