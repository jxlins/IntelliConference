<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import http from '../core/workflowHttp'
import { executionHeaders } from './execution'

const props = defineProps<{ conferenceId: number | string; code: 'MAIL' | 'SEAL' }>()
const route = useRoute()
const loading = ref(false)
const material = ref('')
const approved = ref<number>()
const records = ref<Array<{ id:number; code:string; state:string; summary:string }>>([])
const problem = ref('')
let revision = 0
async function refresh() {
  const ticket = ++revision
  loading.value = true
  approved.value = undefined
  records.value = []
  problem.value = ''
  try {
    const { data } = await http.get(`/api/conferences/${props.conferenceId}/tools/runs`,
      { params: { taskId: route.query.fromTask } })
    if (ticket === revision) records.value = data.data.filter((r: {code:string}) => r.code === props.code)
  } catch {
    if (ticket === revision) problem.value = '无法读取审批记录，请检查任务权限'
  } finally { if (ticket === revision) loading.value = false }
}
function headers() {
  if (loading.value || problem.value) throw new Error('请先刷新并核对审批状态')
  const h = executionHeaders(route.query)
  if (approved.value) {
    h['X-Tool-Intent'] = 'EXECUTE'
    h['X-Approval-Id'] = String(approved.value)
  } else {
    if (!/^[a-zA-Z0-9_-]{3,48}$/.test(material.value)) throw new Error('请填写 3–48 位材料编号，只用字母、数字、下划线或短横线')
    h['X-Tool-Intent'] = 'REQUEST'
    h['X-Review-Ref'] = material.value
  }
  return h
}
watch(() => [props.conferenceId,route.query.fromTask], refresh, { immediate:true })
defineExpose({ headers, refresh, approved, material })
</script>

<template>
  <section class="approval">
    <strong>{{ approved ? '已选择审批单 #' + approved + ' · 下一步执行一次' : '申请审批 · 当前不会执行' }}</strong>
    <p>先将待核对的完整材料和参数交给会议创建者，再按同一编号申请。申请不执行操作。批准后刷新并选择审批单，原内容只能执行一次。</p>
    <el-select v-model="approved" clearable placeholder="新申请 · 或选择已批准的记录" style="max-width:360px">
      <el-option v-for="row in records.filter(r => r.state === 'APPROVED')" :key="row.id" :value="row.id"
        :label="'#' + row.id + ' ' + (row.summary || '').split(' · SHA256')[0]" />
    </el-select>
    <el-button :loading="loading" @click="refresh">刷新审批</el-button>
    <el-input v-if="!approved" v-model.trim="material" maxlength="48" placeholder="材料编号，请勿填写邮箱或私人信息" />
    <el-alert v-if="problem" :title="problem" type="error" :closable="false" />
    <p v-for="row in records.filter(r => ['PENDING_APPROVAL','REJECTED'].includes(r.state)).slice(0,3)" :key="row.id">
      #{{ row.id }} · {{ row.state === 'REJECTED' ? '已拒绝' : '待审核' }} · {{ (row.summary || '').split(' · SHA256')[0] }}
    </p>
  </section>
</template>
<style scoped>
.approval { margin:16px 0; padding:16px; color:#244568; background:#eef6ff; border-radius:12px; line-height:1.6 }
.approval p { font-size:14px; margin:6px 0 }
.approval .el-input { margin-top:10px }
</style>
