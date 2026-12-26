<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'
import type { Progress } from './paperProgress'

const props = defineProps<{view:Progress; api:string; decisions:Record<string,string>}>()
const emit = defineEmits<{saved:[]}>()
const current = computed(() => props.view.batches?.[0])
const pending = computed(() => props.view.rows.filter(r=>r.paper.decision==='PENDING').length)
const accepted = computed(() => props.view.rows.filter(r=>r.paper.decision==='ACCEPTED').length)
const reference = ref('')
const memo = ref('')
const error = ref('')
const busy = ref(false)
async function sign() {
  if (busy.value || !reference.value.trim() || !memo.value.trim()) return
  busy.value = true
  error.value = ''
  try {
    await http.post(props.api+'/sign',{version:current.value?.version ?? 0,reference:reference.value.trim(),memo:memo.value.trim()})
    ElMessage.success('已签收本版名单，回执已写入会务台账')
    emit('saved')
  } catch (e:any) {
    error.value = e.response?.data?.message || e.message || '签收失败，请刷新核对'
  } finally { busy.value = false }
}
</script>

<template>
  <section class="results">
    <div class="summary">
      <strong>{{ current ? '外部评审结果 · 第 '+current.version+' 版' : '外部评审结果 · 既有名单' }}</strong>
      <el-tag :type="current?.receipt ? 'success' : 'warning'">{{ current?.receipt ? '已签收' : '待签收' }}</el-tag>
      <span>全会 {{ view.rows.length }} 篇 · 录用 {{ accepted }} · 未决 {{ pending }}</span>
    </div>
    <p v-if="pending">请先补录所有未决稿件的最终结果。</p>
    <p v-else-if="current?.receipt">签收回执 {{ current.receipt }} · {{ current.signedAt }}</p>
    <details v-else-if="view.canSign">
      <summary>签收当前完整名单</summary>
      <form @submit.prevent="sign">
        <p>请核对全会名单与外部结果。签收覆盖全部稿件，不受当前筛选影响。保存后会自动登记一条只读交接回执。</p>
        <el-input v-model="reference" maxlength="100" placeholder="新回执编号" :disabled="busy" />
        <el-input v-model="memo" maxlength="1500" placeholder="核对依据或外部通知凭据" :disabled="busy" />
        <p v-if="error" role="alert">{{ error }}</p>
        <el-button native-type="submit" type="primary" :loading="busy" :disabled="!reference.trim() || !memo.trim()">确认签收</el-button>
      </form>
    </details>
    <p v-else>请由秘书或组织者核对并签收完整名单。</p>
    <details v-if="current">
      <summary>查看版本记录</summary>
      <div class="history">
        <details v-for="batch in view.batches" :key="batch.version">
          <summary>第 {{ batch.version }} 版 · {{ batch.source }} · {{ batch.changes.length }} 篇变化</summary>
          <p>{{ batch.time }} · 操作人 {{ batch.actor }} · 共 {{ batch.total }} 篇，录用 {{ batch.accepted }} 篇，未决 {{ batch.pending }} 篇</p>
          <p v-if="batch.receipt">{{ batch.signedAt }} · 签收人 {{ batch.signedBy }} · 回执 {{ batch.receipt }}</p>
          <div v-for="change in batch.changes" :key="change.number">
            {{ change.number }} · {{ change.previous ? decisions[change.previous] : '新增' }} → {{ decisions[change.decision] }}
          </div>
        </details>
      </div>
    </details>
  </section>
</template>

<style scoped>
.results { border:1px solid #c9e4df; border-radius:12px; background:#f4fbfa; color:#254459; margin:14px 0; padding:16px; font-size:14px; overflow-wrap:anywhere }
.summary { display:flex; align-items:center; flex-wrap:wrap; gap:10px }
summary { color:#087568; cursor:pointer; padding:8px 0; font-weight:600 }
form { display:grid; gap:10px; justify-items:start; max-width:500px }
.history { max-height:320px; overflow:auto; padding-left:12px; line-height:1.7 }
p { margin:8px 0; line-height:1.65 }
[role=alert] { color:#a33619 }
</style>
