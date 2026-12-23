<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { Switch } from '@element-plus/icons-vue'
import http from '../utils/http'
import { conferenceLocation } from '../router/navigation'

const props = defineProps<{ current: string; seal?:boolean }>()
interface Meeting { shortName: string; title: string; startTime?: string }
const router = useRouter()
const open = ref(false)
const loading = ref(false)
const error = ref('')
const records = ref<Meeting[]>([])
const selected = ref<Meeting>()
const page = ref(1)
const total = ref(0)
const size = 8
let request = 0

async function load(current: number) {
  const id = ++request
  page.value = current
  error.value = ''
  loading.value = true
  records.value = []
  try {
    const { data } = await http.get('/api/intelli-conf/v1/conference/page', {
      params: { current, size, createUser: localStorage.getItem('username') },
    })
    if (request !== id) return
    if (!(data?.success || data?.code === '0') || !Array.isArray(data.data?.records)) throw new Error()
    records.value = data.data.records
    total.value = Number(data.data.total)
  } catch {
    if (request === id) error.value = '会议列表加载失败，当前页面已保留。'
  } finally {
    if (request === id) loading.value = false
  }
}

function show() {
  selected.value = undefined
  open.value = true
  load(1)
}

function switchMeeting() {
  if (selected.value) router.push(conferenceLocation(props.seal ? 'ElectronicSeal' : 'Dashboard', selected.value.shortName))
}
</script>

<template>
  <el-button :icon="Switch" class="switch" @click="show">{{ seal ? '选择会议' : '切换会议' }}</el-button>
  <el-dialog v-model="open" append-to-body width="min(460px, 94vw)"
    :title="selected ? '确认切换会议' : '切换会议'" @close="request++">
    <template v-if="selected">
      <p v-if="seal">打开「{{ selected.title }}」的电子印章工具？</p>
      <p v-else>将离开 {{ current }}，进入「{{ selected.title }}」工作台。未保存的内容会丢失。</p>
      <el-button @click="open = false">{{ seal ? '返回' : '留在当前会议' }}</el-button>
      <el-button type="primary" @click="switchMeeting">{{ seal ? '确认进入' : '确认切换' }}</el-button>
    </template>
    <p v-else-if="loading" role="status">正在加载会议…</p>
    <div v-else-if="error" role="alert">{{ error }} <el-button @click="load(page)">重试</el-button></div>
    <template v-else>
      <p v-if="!records.length">本页暂无可选会议</p>
      <button v-for="item in records" :key="item.shortName" class="choice"
        :disabled="item.shortName === current" @click="selected = item">
        <strong>{{ item.title }}</strong>
        <span>{{ item.shortName }} · {{ item.startTime?.slice(0,10) || '日期待定' }}
          {{ item.shortName === current ? ' · 当前会议' : '' }}</span>
      </button>
      <el-pagination v-if="total > size" layout="prev, pager, next" :pager-count="5"
        :page-size="size" :total="total" :current-page="page" @current-change="load" />
    </template>
  </el-dialog>
</template>

<style scoped>
.switch { height:44px; color:#08685e; border-color:#b4dcd3; padding:0 10px }
.choice { width:100%; padding:12px; border:0; border-bottom:1px solid #e1e7ee;
  background:white; color:#18364e; font:inherit; text-align:left; cursor:pointer; overflow-wrap:anywhere }
.choice:hover { background:#edf8f6 }
.choice:disabled { background:#f2f4f7; color:#52657b; cursor:default }
.choice span { display:block; margin-top:4px; font-size:13px }
</style>
