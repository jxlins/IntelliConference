<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { isMaterialLink } from './taskRequirements'
import http from '../workflowHttp'

interface Copy { revision:number; description:string; material?:string }
interface Board {
  designated:number|null
  candidates:{id:number;name:string}[]
  history:(Copy & {state:string;reviewer?:number;note?:string;created:string})[]
  receipts:{target:string;revision:number;receiver:number;receivedAt:string}[]
  incoming:(Copy & {source:number;name:string;receivedAt?:string})[]
}
const props = defineProps<{conferenceId:number; taskId:number; editable:boolean; pending:boolean; requiresReview:boolean; revision?:number}>()
const emit = defineEmits<{changed:[]}>()
const url = computed(() => `/api/conferences/${props.conferenceId}/tasks/${props.taskId}/handoff`)
const board = ref<Board>()
const selected = ref(0)
const busy = ref(false)
const error = ref('')
const states:Record<string,string> = { PENDING:'待审核', RETURNED:'已退回', APPROVED:'已批准' }
function name(id:number) {
  const user = board.value?.candidates.find(p => p.id === id)
  return (user?.name || '成员') + ' #' + id
}
async function refresh() {
  error.value = ''
  try {
    const result:Board = (await http.get(url.value)).data.data
    if (!Array.isArray(result?.history) || !Array.isArray(result.incoming)) throw new Error()
    board.value = result
    selected.value = result.designated || 0
  } catch (e:any) {
    board.value = undefined
    error.value = e.response?.data?.message || '无法读取审核与交接记录'
  }
}
watch(() => [url.value,props.revision],refresh,{immediate:true})
async function update(source?:number,revision?:number) {
  if (busy.value) return
  busy.value = true
  try {
    if (source) await http.post(url.value+'/receive',null,{params:{source,revision}})
    else await http.put(url.value+'/reviewer',null,{params:{reviewer:selected.value}})
    ElMessage.success(source ? '已签收该版本' : '审核人设置已保存')
    await refresh()
    emit('changed')
  } catch (e:any) {
    ElMessage.error(e.response?.data?.message || e.message || '操作失败，请刷新')
  } finally { busy.value = false }
}
</script>

<template>
  <el-alert v-if="error" type="error" :title="error" :closable="false"><el-button link @click="refresh">重试</el-button></el-alert>
  <section v-else-if="board && (requiresReview || board.incoming.length)" class="handoff" v-loading="busy">
    <h3 v-if="board.incoming.length">上游交接 · {{ board.incoming.filter(item => !item.receivedAt).length }} 项待签收</h3>
    <article v-for="item in board.incoming" :key="item.source">
      <strong>{{ item.name }} · 第 {{ item.revision }} 版</strong>
      <p>{{ item.description }}</p>
      <a v-if="isMaterialLink(item.material)" :href="item.material" target="_blank" rel="noopener noreferrer">查看已批准材料 ↗</a>
      <p v-else-if="item.material">{{ item.material }}</p>
      <p v-if="item.receivedAt">已签收 · {{ item.receivedAt }}</p>
      <el-button v-else-if="editable && !pending" size="small" type="primary" @click="update(item.source,item.revision)">签收此版本</el-button>
    </article>
    <template v-if="requiresReview">
      <strong>审核与版本{{ revision ? ' · 第 ' + revision + ' 版' : '' }}</strong>
      <p v-if="editable">审核人 · {{ board.designated ? name(board.designated) : '会议创建者或大会主席' }}</p>
      <details v-if="editable && board.candidates.length">
        <summary>调整审核人</summary>
        <div class="controls">
        <el-select v-model="selected" filterable aria-label="指定审核人">
          <el-option :value="0" label="默认 · 创建者或大会主席" />
          <el-option v-for="user in board.candidates" :key="user.id" :value="user.id" :label="name(user.id)" />
        </el-select>
        <el-button :disabled="selected === (board.designated || 0)" @click="update()">保存审核人</el-button>
        </div>
      </details>
      <p v-for="r in board.receipts" :key="r.target + r.receivedAt + r.receiver">
        {{ r.target }} · 成员 #{{ r.receiver }} 于 {{ r.receivedAt }} 签收第 {{ r.revision }} 版
      </p>
      <details v-if="board.history.length">
        <summary>查看提交记录（{{ board.history.length }}）</summary>
        <article v-for="v in board.history" :key="v.revision">
          <strong>第 {{ v.revision }} 版 · {{ states[v.state] }} · {{ v.created }}</strong>
          <p>{{ v.description }}</p>
          <a v-if="isMaterialLink(v.material)" :href="v.material" target="_blank" rel="noopener noreferrer">本版材料 ↗</a>
          <p v-else-if="v.material">{{ v.material }}</p>
          <p v-if="v.note">审核人 {{ v.reviewer ? name(v.reviewer) : '待确认' }} · {{ v.note }}</p>
        </article>
      </details>
    </template>
  </section>
</template>

<style scoped>
.handoff { background:#f2f7fc; color:#17324d; padding:16px; margin:12px 0; border-radius:12px; overflow-wrap:anywhere; font-size:14px }
.controls { display:flex; gap:10px; flex-wrap:wrap; margin-top:12px }
.controls :deep(.el-select) { flex:1 1 190px; min-width:0 }
.handoff :deep(.el-button) { min-height:40px }
h3 { margin:0; font-size:16px }
article,details { margin:10px 0; border-top:1px solid #dae5ed; padding-top:10px }
p { white-space:pre-wrap; line-height:1.6 }
a,summary { cursor:pointer; color:#145d99; margin-right:12px }
</style>
