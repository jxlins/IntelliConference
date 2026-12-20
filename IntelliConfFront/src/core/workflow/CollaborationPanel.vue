<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'

interface Entry {
  key:string; taskId:number; taskName:string; title:string; action:Action; revision:number
  assignee:number; actor:number; note:string; material:string; created:string; instructions:string
}
interface Board {
  people:Array<{id:number; name:string}>; items:Entry[]; transfers:string[]; editable:boolean
}
const labels = { CREATE:'拆分子任务', TRANSFER:'转交', DONE:'提交结果', CANCEL:'取消子任务' }
type Action = keyof typeof labels
const emit = defineEmits<{ pending:[count:number] }>()
const props = defineProps<{ conferenceId:number; taskId?:number }>()
const board = ref<Board>()
const error = ref('')
const loading = ref(false)
const draft = ref<{ action:Action; item?:Entry; title:string; note:string; material:string; assignee?:number }>()
const current = computed(() => {
  const latest = new Map<string,Entry>()
  for (const item of board.value?.items || []) if (!latest.has(item.key)) latest.set(item.key,item)
  return Array.from(latest.values())
})
const pending = computed(() => current.value.filter(open))
function open(item:Entry) { return item.action === 'CREATE' || item.action === 'TRANSFER' }
function person(id:number) {
  const name = board.value?.people.find(p => p.id === id)?.name
  return name ? name + ' #' + id : '#' + id
}
const endpoint = computed(() => '/api/conferences/' + props.conferenceId + '/subtasks')
let version = 0
async function load() {
  const request = ++version
  loading.value = true
  error.value = ''
  board.value = undefined
  draft.value = undefined
  try {
    const { data } = await http.get(endpoint.value, { params:{ taskId:props.taskId } })
    if (request === version) {
      board.value = data.data
      emit('pending',pending.value.length)
    }
  } catch (e:any) {
    if (request === version) error.value = e.response?.data?.message || e.message || '协作任务加载失败'
  } finally { if (request === version) loading.value = false }
}
watch(() => [props.conferenceId,props.taskId],load,{immediate:true})
function start(action:Action,item?:Entry) {
  draft.value = { action,item,title:item?.title || '',note:'',material:'' }
}
async function save() {
  const form = draft.value
  if (!form || loading.value) return
  loading.value = true
  try {
    await http.post(endpoint.value + '/' + (props.taskId ?? form.item?.taskId), {
      key:form.item?.key,revision:form.item?.revision ?? 0,action:form.action,title:form.title,
      assignee:form.assignee,note:form.note,material:form.material,
    })
    ElMessage.success('协作记录已保存')
    await load()
  } catch (e:any) { ElMessage.error(e.response?.data?.message || e.message || '保存失败') }
  finally { loading.value = false }
}
</script>

<template>
  <section class="collab" v-loading="loading">
    <header>
      <strong>{{ taskId ? '任务协作' : '我协作的子任务' }} · {{ pending.length }} 项待办</strong>
      <el-button link @click="load">刷新协作</el-button>
      <el-button v-if="board?.editable" type="primary" plain size="small" @click="start('CREATE')">拆分子任务</el-button>
    </header>
    <p v-if="taskId && pending.length">全部子任务完成或取消后，才能提交主任务。</p>
    <el-alert v-if="error" type="error" :title="error" :closable="false" />
    <el-form v-if="draft" label-position="top" @submit.prevent>
      <h4>{{ labels[draft.action] }} {{ draft.item?.title }}</h4>
      <el-form-item v-if="draft.action === 'CREATE'" label="子任务名称">
        <el-input v-model.trim="draft.title" maxlength="150" />
      </el-form-item>
      <el-form-item v-if="['CREATE','TRANSFER'].includes(draft.action)" label="交给本会议成员">
        <el-select v-model="draft.assignee" filterable placeholder="选择协作者">
          <el-option v-for="p in board?.people" :key="p.id" :value="p.id" :label="person(p.id)" :disabled="p.id === draft.item?.assignee" />
        </el-select>
      </el-form-item>
      <el-form-item label="说明（必填）">
        <el-input v-model.trim="draft.note" type="textarea" maxlength="1000" :rows="3" placeholder="填写要求、交接事项、完成结果或取消原因" />
      </el-form-item>
      <el-form-item label="材料链接（可选）">
        <el-input v-model.trim="draft.material" maxlength="1000" placeholder="https://… 请自行设置共享范围" />
      </el-form-item>
      <p v-if="draft.action === 'TRANSFER'">留空将沿用原材料链接。转交后请同步调整外部文件共享权限。</p>
      <el-button type="primary" :disabled="!draft.title || !draft.note || (['CREATE','TRANSFER'].includes(draft.action) && !draft.assignee)" @click="save">确认{{ labels[draft.action] }}</el-button>
      <el-button @click="draft = undefined">返回</el-button>
    </el-form>
    <article v-for="entry in current" :key="entry.key">
      <small>{{ taskId ? person(entry.assignee) : entry.taskName }} · {{ open(entry) ? '待处理' : entry.action === 'DONE' ? '已完成' : '已取消' }}</small>
      <h4>{{ entry.title }}</h4>
      <p>{{ entry.instructions }}</p>
      <p v-if="entry.revision > 1">{{ labels[entry.action] }} · {{ entry.note }}</p>
      <a v-if="entry.material" :href="entry.material" target="_blank" rel="noopener noreferrer">查看材料 ↗</a>
      <div v-if="open(entry) && !draft">
        <el-button v-if="!taskId" type="primary" size="small" @click="start('DONE',entry)">提交结果</el-button>
        <template v-else-if="board?.editable">
          <el-button size="small" @click="start('TRANSFER',entry)">转交</el-button>
          <el-button size="small" @click="start('CANCEL',entry)">取消子任务</el-button>
        </template>
      </div>
    </article>
    <details v-if="taskId && board && (board.items.length || board.transfers.length)">
      <summary>协作与转交记录</summary>
      <p v-for="(line,i) in board.transfers" :key="i">主任务 · {{ line }}</p>
      <p v-for="r in board.items" :key="r.key + r.revision">{{ r.created }} · {{ person(r.actor) }} · {{ labels[r.action] }} · {{ r.title }} → {{ person(r.assignee) }} · {{ r.note }}
        <a v-if="r.material" :href="r.material" target="_blank" rel="noopener noreferrer">材料</a>
      </p>
    </details>
  </section>
</template>

<style scoped>
.collab { padding:16px; margin:12px 0; border:1px solid #dbe5ee; border-radius:12px; background:white; color:#17324d; overflow-wrap:anywhere }
header { display:flex; align-items:center; gap:8px; flex-wrap:wrap }
header strong { margin-right:auto }
article,details,form { margin-top:12px; padding-top:12px; border-top:1px solid #e4ecf3 }
form { padding:14px; background:#f5f9fd }
h4,p { margin:6px 0 }
p,small { color:#52677d; font-size:14px; white-space:pre-wrap; line-height:1.6 }
summary,a { cursor:pointer; color:#145d99; font-size:14px }
article div { margin-top:10px }
</style>
