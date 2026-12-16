<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../workflowHttp'
import { resolveConferenceId } from '../conference'
import { conferenceLocation, getConferenceId } from '../../router/navigation'

interface Submission { number: string; title: string; decision: string }
interface Reviewer { id: number; name: string; institution: string; email: string; workload: number }
interface Assignment { number: string; reviewerId: number; name: string; state: string; note: string; due: string; warning: string }
interface Decision { number: string; revision: number; previous: string; proposed: string; proposer: string; reason: string
  state: string; submitted: string; checker?: string; comment?: string; checked?: string; mayCheck: boolean }
interface Board { decisions: Decision[]; papers: Submission[]; reviewers: Reviewer[]; assignments: Assignment[]; organizer: boolean; archived: boolean }

const route = useRoute()
const router = useRouter()
const key = getConferenceId(route.query)
const api = ref('')
const board = ref<Board>()
const busy = ref(false)
const problem = ref('')
const selected = ref('')
const keyword = ref('')
const filter = ref('全部')
const reviewer = ref<number>()
const due = ref('')
const statuses: Record<string,string> = { PENDING: '待决议', ACCEPTED: '录用', REJECTED: '拒稿', WITHDRAWN: '撤稿',
  SUBMITTED: '待复核', APPROVED: '通过', RETURNED: '退回', CANCELLED: '已取消', ASSIGNED: '待返回', DECLINED: '拒审', COMPLETED: '已返回', CONFLICT: '已回避' }
const paper = computed(() => board.value?.papers.find(p => p.number === selected.value))
const today = new Date().toLocaleDateString('sv-SE')
const items = computed(() => {
  const grouped = new Map<string,Assignment[]>()
  for (const a of board.value?.assignments || []) {
    if (!grouped.has(a.number)) grouped.set(a.number, [])
    grouped.get(a.number)!.push(a)
  }
  const submitted = new Set(board.value?.decisions.filter(d => d.state === 'SUBMITTED').map(d => d.number))
  return (board.value?.papers || []).map(p => {
    const list = grouped.get(p.number) || []
    const active = list.filter(a => ['ASSIGNED','COMPLETED'].includes(a.state))
    const returned = active.filter(a => a.state === 'COMPLETED').length
    const stage = submitted.has(p.number) ? '待复核' : p.decision !== 'PENDING' ? statuses[p.decision] :
      active.some(a => a.warning) ? '需回避' : !active.length ? '待分派' :
      active.some(a => a.state === 'ASSIGNED' && a.due < today) ? '已逾期' :
      returned === active.length ? '待决议' : '评审中'
    return { ...p, list, stage, progress: active.length ? returned + ' / ' + active.length : '—' }
  })
})
const history = computed(() => items.value.find(i => i.number === selected.value)?.list || [])
const visible = computed(() => items.value.filter(i => (filter.value === '全部' || filter.value === i.stage)
  && (i.number + ' ' + i.title).toLowerCase().includes(keyword.value.trim().toLowerCase())))
const versions = computed(() => board.value?.decisions.filter(d => d.number === selected.value) || [])
const last = computed(() => versions.value[0])
const awaiting = computed(() => last.value?.state === 'SUBMITTED')
const ready = computed(() => history.value.some(a => a.state === 'COMPLETED')
  && !history.value.some(a => a.state === 'ASSIGNED' || (a.state === 'COMPLETED' && a.warning)))
const open = computed(() => !awaiting.value && paper.value?.decision === 'PENDING' && !board.value?.archived)
const choices = computed(() => (board.value?.reviewers || [])
  .filter(r => !history.value.some(a => a.reviewerId === r.id)).sort((a,b) => a.workload-b.workload))

async function load() {
  busy.value = true
  problem.value = ''
  try {
    api.value = `/api/conferences/${await resolveConferenceId(key)}/reviews`
    board.value = (await http.get(api.value)).data.data
  } catch (e: any) { problem.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
}
async function submit(action: string, payload: object) {
  if (!paper.value || busy.value) return
  busy.value = true
  try {
    await http.post(api.value + '/' + action, { ...payload, number: paper.value.number })
    reviewer.value = undefined
    ElMessage.success('已保存')
    await load()
  } catch (e: any) { ElMessage.error(e.response?.data?.message || e.message) }
  finally { busy.value = false }
}
async function record(a: Assignment, state: string) {
  const input = await ElMessageBox.prompt(state === 'COMPLETED' ? '登记外部评审意见' : '填写拒审或利益冲突原因',
    a.name, { inputType: 'textarea', inputPattern: /\S/, inputErrorMessage: '请填写内容' }).catch(() => null)
  if (input && selected.value === a.number) await submit('assignments', { reviewerId: a.reviewerId, state, note: input.value })
}
async function decide(action: string, label: string) {
  const number = selected.value
  const revision = last.value?.revision || 0
  const input = await ElMessageBox.prompt('请填写理由或审核意见', number + ' · ' + label, {
    inputType: 'textarea', inputPattern: /\S/, inputErrorMessage: '请填写内容', confirmButtonText: label, cancelButtonText: '取消',
  }).catch(() => null)
  if (input && selected.value === number) await submit('decisions', { revision, action, note: input.value })
}
function inspect(p: Submission) {
  reviewer.value = undefined
  selected.value = p.number
}
onMounted(load)
</script>

<template>
  <main class="reviews" v-loading="busy">
    <header>
      <div><small>{{ key }} · 程序委员会</small><h1>论文评审</h1></div>
      <div>
        <el-button @click="load">刷新</el-button>
        <el-button v-if="board?.organizer" type="primary" @click="router.push(conferenceLocation('PaperLedger',key))">导入投稿</el-button>
      </div>
    </header>
    <el-alert v-if="problem" :title="problem" type="error" :closable="false" />
    <template v-else-if="board">
      <el-alert v-if="board.archived" title="会议已归档，仅可查阅" type="info" :closable="false" />
      <div class="filters">
        <button v-for="f in ['全部','待分派','评审中','已逾期','需回避','待决议','待复核','录用','拒稿','撤稿']" :key="f"
          :aria-pressed="filter === f" @click="filter = f">{{ f }} <b>{{ f === '全部' ? items.length : items.filter(i => i.stage === f).length }}</b></button>
      </div>
      <el-input v-model="keyword" clearable placeholder="按论文编号或标题搜索" class="search" />
      <el-table :data="visible" empty-text="暂无匹配稿件" stripe @row-click="inspect">
        <el-table-column label="编号" prop="number" width="130" />
        <el-table-column label="论文标题" prop="title" min-width="240" />
        <el-table-column label="已返回 / 有效分派" prop="progress" width="160" />
        <el-table-column label="状态" prop="stage" width="110" />
        <el-table-column width="92" fixed="right"><template #default="{row}"><el-button link type="primary" @click.stop="inspect(row)">办理</el-button></template></el-table-column>
      </el-table>
    </template>
    <el-drawer :model-value="!!paper" size="min(600px,100vw)" :title="selected + ' · 评审记录'" @close="selected = ''">
      <template v-if="paper && board">
        <h2>{{ paper.title }}</h2>
        <section v-if="open">
          <h3>分派审稿人</h3>
          <p>按当前待审量排序。系统会拦截作者本人和同单位人员，其他利益冲突请人工核对。</p>
          <el-select v-model="reviewer" filterable placeholder="从本会议审稿人中选择" no-data-text="无可用人选，请先在会议名册登记审稿人">
            <el-option v-for="r in choices" :key="r.id" :value="r.id" :label="[r.name,r.email,r.institution,r.workload+' 篇待审'].filter(Boolean).join(' · ')" />
          </el-select>
          <div class="actions">
            <el-date-picker v-model="due" type="date" value-format="YYYY-MM-DD" placeholder="评审截止日" />
            <el-button type="primary" :disabled="busy || !reviewer || !due" @click="submit('assignments',{ reviewerId: reviewer, state:'ASSIGNED', due })">确认分派</el-button>
          </div>
        </section>
        <article v-for="a in history" :key="a.reviewerId">
          <strong>{{ a.name }} · {{ statuses[a.state] }}</strong>　{{ a.due }}
          <p v-if="a.note">{{ a.note }}</p>
          <el-alert v-if="a.warning && ['ASSIGNED','COMPLETED'].includes(a.state)" :title="a.warning" type="warning" :closable="false" />
          <div class="actions" v-if="open">
            <el-button v-if="a.state === 'ASSIGNED' && !a.warning" @click="record(a,'COMPLETED')">登记意见</el-button>
            <el-button v-if="a.state === 'ASSIGNED'" @click="record(a,'DECLINED')">拒审</el-button>
            <el-button v-if="['ASSIGNED','COMPLETED'].includes(a.state)" @click="record(a,'CONFLICT')">利益冲突回避</el-button>
          </div>
        </article>
        <section>
          <h3>决议 · 当前{{ statuses[paper.decision] }}</h3>
          <template v-if="!board.archived && paper.decision !== 'WITHDRAWN'">
            <template v-if="awaiting">
              <p>拟{{ statuses[last!.proposed] }}，需另一位评审管理人员复核。</p>
              <div v-if="last?.mayCheck" class="actions">
                <el-button @click="decide('RETURN','退回修改')">退回修改</el-button>
                <el-button type="primary" @click="decide('APPROVE','批准决议')">批准决议</el-button>
              </div>
            </template>
            <div v-else class="actions">
              <el-button v-if="paper.decision !== 'ACCEPTED'" :disabled="!ready" type="primary" @click="decide('ACCEPTED','提议录用')">提议录用</el-button>
              <el-button v-if="paper.decision !== 'REJECTED'" :disabled="!ready" @click="decide('REJECTED','提议拒稿')">提议拒稿</el-button>
              <el-button type="danger" plain @click="decide('WITHDRAWN','申请撤稿')">申请撤稿</el-button>
            </div>
          </template>
          <article v-for="d in versions" :key="d.revision">
            <strong>第 {{ d.revision }} 版 · {{ statuses[d.previous] }} → {{ statuses[d.proposed] }} · {{ statuses[d.state] }}</strong>
            <p>{{ d.submitted }} · 提交人 {{ d.proposer }} · {{ d.reason }}</p>
            <p v-if="d.checker">{{ d.checked }} · 复核人 {{ d.checker }} · {{ d.comment }}</p>
          </article>
        </section>
      </template>
    </el-drawer>
  </main>
</template>

<style scoped>
.reviews { max-width: 1180px; margin: 32px auto; padding: 0 22px; color: #15334d; }
header,.filters,.actions { display:flex; align-items:center; flex-wrap:wrap; gap: 10px; margin: 16px 0; }
header { justify-content:space-between; }
h1 { font-size:28px; margin:6px 0; }
h2 { font-size:19px; overflow-wrap:anywhere; }
small,p { color:#50677c; line-height:1.65; overflow-wrap:anywhere; }
.filters button { cursor:pointer; background:white; color:#324f66; border:1px solid #dbe5ed; border-radius:8px; padding:10px 14px; }
.filters button[aria-pressed=true] { background:#174768; color:white; }
.filters b { margin-left:4px; }
.search { max-width:400px; margin: 6px 0 14px; }
section,article { border-top:1px solid #e1e8ee; padding:16px 0; }
.actions :deep(.el-button) { margin-left:0; }
</style>
