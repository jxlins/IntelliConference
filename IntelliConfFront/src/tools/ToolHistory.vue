<script setup lang="ts">
import RecordFilters from '../core/data/RecordFilters.vue'
import { matches } from '../core/data/listView'
import { computed, ref, watch } from 'vue'
import http from '../core/workflowHttp'
import { ElMessage, ElMessageBox } from 'element-plus'

const props = defineProps<{ conferenceId: number | string; taskId?: number; canReview?: boolean }>()
interface Run { id: number; taskId?: number; code: string; actor: string; state: string; summary: string; createdAt: string }
const records = ref<Run[]>([])
const error = ref(false)
const loading = ref(false)
const labels: Record<string, string> = { MAIL: '邮件', SEAL: '用印', INVITATION: '邀请函', DISCOVERY: '作者发现' }
const states: Record<string, string> = { SUCCESS: '成功', PARTIAL: '部分失败', FAILED: '失败', RUNNING: '结果待确认',
  PENDING_APPROVAL:'待批准', APPROVED:'已批准，待负责人执行', REJECTED:'已拒绝', INVALIDATED:'已失效' }
const query = ref('')
const state = ref('')
const deciding = ref(false)
const shown = computed(() => records.value.filter(run => (!state.value || state.value === run.state)
  && matches(query.value,run.id,run.actor,run.taskId,run.summary,labels[run.code] || run.code)))
async function review(run: Run, approve: boolean) {
  if (!props.canReview || deciding.value || loading.value) return
  const request = revision
  const context = [labels[run.code] || run.code,run.actor,run.summary].filter(Boolean).join(' · ')
  const answer = await ElMessageBox.confirm(context + '\n' + (approve
    ? '请核对编号对应的完整材料、收件人或用印参数。系统仅保存摘要，未核对原件请勿批准。批准后负责人可执行一次。'
    : '拒绝该申请后，负责人需重新提交。'), '审批单 #' + run.id, { confirmButtonText: approve ? '已核对并批准' : '拒绝申请', cancelButtonText:'取消' })
    .then(() => true, () => false)
  if (!answer || request !== revision) return
  deciding.value = true
  try {
    await http.post(`/api/conferences/${props.conferenceId}/tools/runs/${run.id}/review`,null,
      { params:{ taskId:run.taskId, code:run.code, approve } })
    await refresh()
  } catch (e:any) { ElMessage.error(e.response?.data?.message || e.message || '操作失败') }
  finally { deciding.value = false }
}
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
    if (current === revision) { records.value = []; error.value = true }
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
  <section v-if="!taskId || records.length || error" class="history">
    <header><strong>审批与执行记录</strong><el-button link type="primary" :loading="loading" @click="refresh">刷新</el-button></header>
    <p v-if="error">无法读取记录，请检查组织者权限及数据库版本。</p>
    <p v-else-if="!records.length && !loading">暂无执行记录</p>
    <RecordFilters v-if="!taskId && records.length" v-model="query" v-model:state="state" :options="states"
      :count="shown.length" :total="records.length" placeholder="工具、单号、操作人或结果摘要" />
    <p v-if="records.length && !shown.length">没有匹配记录，请调整筛选。</p>
    <article v-for="run in shown" :key="run.id">
      <strong>#{{ run.id }} · {{ labels[run.code] || run.code }} · {{ states[run.state] || run.state }}</strong>
      <small>{{ run.createdAt ? run.createdAt + ' · ' : '' }}操作人 {{ run.actor }} · {{ run.taskId ? '任务 ' + run.taskId : '独立使用' }}</small>
      <p v-if="run.state === 'RUNNING'">请先核对实际结果，避免重复执行。</p>
      <p>{{ run.summary || '请先核对实际操作结果，避免重复执行。' }}</p>
      <div v-if="canReview && run.state === 'PENDING_APPROVAL'">
        <el-button type="primary" size="small" :disabled="deciding || loading" @click="review(run,true)">批准一次</el-button>
        <el-button type="danger" size="small" :disabled="deciding || loading" @click="review(run,false)">拒绝</el-button>
      </div>
    </article>
  </section>
</template>

<style scoped>
.history { overflow-wrap:anywhere }
.history { margin: 24px 0; color: #19394d; }
header { display: flex; align-items: center; justify-content: space-between; }
article { margin:10px 0; background:white; border-radius:12px; padding:16px; border-bottom: 1px solid #dae5ed; }
small { display: block; margin-top: 6px; color: #586d80; }
p { margin: 6px 0; font-size: 14px; overflow-wrap: anywhere; }
article :deep(.el-button) { min-height:40px; margin-top:8px }
</style>
