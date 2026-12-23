<script setup lang="ts">
import { matches } from '../core/data/listView'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { conferenceLocation } from '../router/navigation'
import http from '../utils/http'
import ToolHistory from './ToolHistory.vue'

const props = defineProps<{ conferenceId: number | string; shortName: string; taskId?: number; showHistory?: boolean }>()
const router = useRouter()
const routes = { DISCOVERY:'AuthorDiscovery', REGISTRATION_GAPS:'Registration', DELIVERY:'Program', SEAL: 'ElectronicSeal', MAIL: 'MailCompose', INVITATION: 'InvitationGateway' } as const
interface Tool { code: keyof typeof routes; name: string; input: string; output: string }
const tools = ref<Tool[]>([])
const error = ref('')
const loading = ref(false)
const opening = ref(false)
const search = ref('')
const shown = computed(() => tools.value.filter(t => matches(search.value,t.name,t.input,t.output)))
let revision = 0
onBeforeUnmount(() => { revision++ })

async function reload() {
  const current = ++revision
  tools.value = []
  error.value = ''
  loading.value = true
  try {
    const { data } = await http.get(`/api/conferences/${props.conferenceId}/tools`, { params: { taskId: props.taskId } })
    if (current !== revision) return
    if (data.code !== '0') throw new Error(data.message)
    tools.value = data.data.filter((item: Tool) => Object.keys(routes).includes(item.code))
  } catch {
    if (current === revision) error.value = '无法加载可用工具'
  } finally {
    if (current === revision) loading.value = false
  }
}

async function launch(tool: Tool) {
  if (opening.value) return
  const current = revision
  opening.value = true
  try {
    const { data } = await http.post(`/api/conferences/${props.conferenceId}/tools/${tool.code}/open`,
      null, { params: { taskId: props.taskId } })
    if (current !== revision) return
    const result = data.data
    if (data.code !== '0' || result?.route !== routes[tool.code] ||
        String(result.conferenceId) !== String(props.conferenceId) ||
        String(result.taskId ?? '') !== String(props.taskId ?? '')) {
      throw new Error(data.message || '工具上下文已失效')
    }
    await router.push(conferenceLocation(routes[tool.code], props.shortName, {
      fromTask: props.taskId ? String(props.taskId) : undefined,
      panel: tool.code === 'REGISTRATION_GAPS' ? 'gaps' : tool.code === 'DELIVERY' ? 'delivery' : undefined,
    }))
  } catch (e: any) {
    ElMessage.error(e.response?.data?.message || e.message || '打开失败')
  } finally {
    opening.value = false
  }
}
watch(() => [props.conferenceId, props.shortName, props.taskId], reload, { immediate: true })
</script>

<template>
  <ToolHistory v-if="showHistory && taskId && tools.length" :conference-id="conferenceId" :task-id="taskId" />
  <section v-if="!taskId || tools.length || error" class="tool-list">
    <h3 v-if="taskId">任务工具</h3>
    <el-skeleton v-if="loading" :rows="2" animated />
    <div v-else-if="error">{{ error }} <el-button link type="primary" @click="reload">重试</el-button></div>
    <el-empty v-else-if="!tools.length" description="本会议暂无可用工具，请联系组织者核对权限" />
    <div v-else-if="!taskId" class="lookup">
      <h2>可用工具 · {{ shown.length }}</h2>
      <el-input v-model="search" clearable placeholder="搜索工具、所需材料或输出结果" aria-label="搜索工具" />
    </div>
    <p v-if="tools.length && !shown.length">没有匹配的工具，请更换关键词或清空搜索。</p>
    <div :class="{catalog:!taskId, four:!taskId && shown.length === 4}">
    <article v-for="tool in shown" :key="tool.code">
      <div><strong>{{ tool.name }}</strong><p>准备 · {{ tool.input }}</p><p>结果 · {{ tool.output }}</p></div>
      <el-button type="primary" plain :aria-label="'打开' + tool.name" :disabled="opening" @click="launch(tool)">打开</el-button>
    </article>
    </div>
  </section>
</template>

<style scoped>
.tool-list { margin: 16px 0; color: #183750; }
article { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: 10px 0; padding: 18px; border: 1px solid #d8e5ef; border-radius: 12px; background: #fff; }
p { margin: 5px 0 0; font-size: 13px; color: #52667c; line-height: 1.6; }
.catalog { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,340px),1fr)); gap:16px }
@media(min-width:1000px){.catalog.four { grid-template-columns:repeat(2,minmax(0,1fr)) }}
.catalog article { margin:0; border-top:3px solid #087568; overflow-wrap:anywhere }
.lookup { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:10px; margin-bottom:16px }
.lookup h2 { margin:0; font-size:18px }
.lookup .el-input { max-width:360px }
article .el-button { min-height:44px }
</style>
