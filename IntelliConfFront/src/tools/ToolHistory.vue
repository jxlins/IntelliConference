<script setup lang="ts">
import { ref, watch } from 'vue'
import http from '../utils/http'

const props = defineProps<{ conferenceId: number; taskId?: number }>()
interface Run { id: number; taskId?: number; code: string; actor: string; state: string; summary: string; createdAt: string }
const records = ref<Run[]>([])
const error = ref(false)
const loading = ref(false)
const labels: Record<string, string> = { MAIL: '邮件', SEAL: '用印', INVITATION: '邀请函配置' }
const states: Record<string, string> = { SUCCESS: '成功', PARTIAL: '部分失败', FAILED: '失败', RUNNING: '结果待确认' }
let revision = 0
async function refresh() {
  const current = ++revision
  loading.value = true
  error.value = false
  try {
    const { data } = await http.get(`/api/conferences/${props.conferenceId}/tools/runs`,
      { params: { taskId: props.taskId } })
    if (current !== revision) return
    records.value = data.code === '0' ? data.data : []
    error.value = data.code !== '0'
  } catch {
    if (current === revision) error.value = true
  } finally {
    if (current === revision) loading.value = false
  }
}
watch(() => [props.conferenceId, props.taskId], () => {
  records.value = []
  void refresh()
}, { immediate: true })
</script>

<template>
  <section v-if="!taskId || records.length" class="history">
    <header><strong>最近执行记录</strong><el-button link type="primary" :loading="loading" @click="refresh">刷新</el-button></header>
    <p v-if="error">无法读取记录，请检查组织者权限及数据库版本。</p>
    <p v-else-if="!records.length && !loading">暂无执行记录</p>
    <article v-for="run in records" :key="run.id">
      <strong>{{ labels[run.code] || run.code }} · {{ states[run.state] || run.state }}</strong>
      <small>{{ run.createdAt }} · 操作人 {{ run.actor }} · {{ run.taskId ? '任务 ' + run.taskId : '独立使用' }}</small>
      <p>{{ run.summary || '请先核对实际操作结果，避免重复执行。' }}</p>
    </article>
  </section>
</template>

<style scoped>
.history { margin: 24px 0; color: #19394d; }
header { display: flex; align-items: center; justify-content: space-between; }
article { padding: 14px 0; border-bottom: 1px solid #dae5ed; }
small { display: block; margin-top: 6px; color: #586d80; }
p { margin: 6px 0; font-size: 14px; overflow-wrap: anywhere; }
</style>
