<script setup lang="ts">
import { ref, watch } from 'vue'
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
let revision = 0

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
    <article v-for="tool in tools" :key="tool.code">
      <div><strong>{{ tool.name }}</strong><p>{{ tool.input }} → {{ tool.output }}</p></div>
      <el-button type="primary" plain :disabled="opening" @click="launch(tool)">打开</el-button>
    </article>
  </section>
</template>

<style scoped>
.tool-list { margin: 16px 0; color: #183750; }
article { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: 10px 0; padding: 18px; border: 1px solid #d8e5ef; border-radius: 12px; background: #fff; }
p { margin: 5px 0 0; font-size: 13px; color: #52667c; line-height: 1.6; }
</style>
