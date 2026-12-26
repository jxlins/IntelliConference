<script setup lang="ts">
import BusinessHeader from './BusinessHeader.vue'
import RecordFilters from './RecordFilters.vue'
import { matches, useCompactTable } from './listView'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import http from '../../utils/http'
import { resolveConference } from '../conference'
import { getConferenceId } from '../../router/navigation'

import PaperProgressDrawer from './PaperProgressDrawer.vue'
import ResultBatches from './ResultBatches.vue'
import { gapNames, gaps, type Gap, type Paper, type Progress, type ProgressRow } from './paperProgress'
interface Change { paper: Paper; status: string }
const route = useRoute()
const compact = useCompactTable()
const state = ref('')
const shortName = computed(() => getConferenceId(route.query))
const search = ref('')
const archivedPage = ref(false)
const progress = ref<Progress>()
const api = ref('')
const selected = ref<ProgressRow>()
const gap = ref<Gap | 'PENDING_REVIEW' | ''>('')
const papers = computed(() => {
  const view = progress.value
  return view ? view.rows.map(row => ({...row.paper, detail:row, missing:gaps(row,view.publication),
    pending:row.exceptions?.some(e => e.decision==='PENDING' && !e.closeNote)})) : []
})
const pendingCount = computed(() => papers.value.filter(row => row.pending).length)
const filtered = computed(() => papers.value.filter(row => (!state.value || row.decision === state.value)
  && (gap.value==='PENDING_REVIEW' ? row.pending : !gap.value || row.missing.includes(gap.value))
  && matches(search.value,row.number,row.title,...row.authors,...row.detail.slots.flatMap(s=>[s.speaker,s.presenter,s.number]))))
const counts = computed(() => {
  const result = new Map<Gap,number>()
  for (const row of papers.value) for (const key of row.missing) result.set(key,(result.get(key) || 0)+1)
  return result
})
const text = ref('')
const source = ref('')
const preview = ref<Change[]>([])
const canImport = ref(false)
const busy = ref(false)
const problem = ref('')
const ready = computed(() => preview.value.some(c => ['新增', '补录决议'].includes(c.status)) &&
  preview.value.every(c => ['新增', '已存在', '补录决议'].includes(c.status)))
const decisions: Record<string, string> = { PENDING: '待决议', ACCEPTED: '录用', REJECTED: '拒稿', WITHDRAWN: '撤稿' }

function rows(): Paper[] {
  const lines = text.value.split(/\r?\n/).filter(line => line.trim())
  if (!lines.length || lines.length > 500) throw new Error('每批请提供 1 至 500 篇论文')
  return lines.map((line, index) => {
    const fields = line.split('\t').map(s => s.trim())
    const [number, title, decision, emails] = fields
    if (fields.length !== 4 || !number || !title || !decision || !Object.keys(decisions).includes(decision) || !emails) {
      throw new Error(`第 ${index + 1} 行缺少列或状态不正确，请按示例检查`)
    }
    return { number, title, decision, authors: emails.split(/[;；]/).map(s => s.trim()) }
  })
}

let latest = 0
async function request(action: 'list' | 'preview' | 'confirm') {
  const id = ++latest
  const key = shortName.value
  if (action === 'list') { progress.value = undefined; preview.value = []; canImport.value = false }
  selected.value = undefined
  busy.value = true
  problem.value = ''
  try {
    const { id:conferenceId, access, archived } = await resolveConference(key)
    if (id !== latest || key !== shortName.value) return
    archivedPage.value = archived
    canImport.value = !!access?.paperRead && !!access.paperWrite && !archived
    if (!access?.paperRead || (action !== 'list' && !canImport.value)) throw new Error('无权执行此操作')
    const url = `/api/conferences/${conferenceId}/papers`
    if (action !== 'list') {
      const { data } = await http.post(url + '/' + action, { rows: rows(),source:source.value.trim(),
        version:progress.value?.batches?.[0]?.version ?? 0 })
      if (id !== latest) return
      if (data.code !== '0') throw new Error(data.message || '请检查编号、状态与邮箱格式')
      if (action === 'preview') {
        preview.value = data.data
        return
      }
      text.value = ''
      source.value = ''
      preview.value = []
      ElMessage.success('导入成功')
    }
    const { data } = await http.get(url + '/progress')
    if (id !== latest) return
    if (data.code !== '0') throw new Error(data.message || '无法获取论文')
    api.value = url
    progress.value = data.data
    if (gap.value==='PENDING_REVIEW' ? !pendingCount.value : gap.value && !counts.value.has(gap.value)) gap.value = ''
  } catch (e: any) {
    if (id === latest) {
      progress.value = undefined
      preview.value = []
      problem.value = e.response?.data?.message || e.message || '请求失败'
    }
  } finally {
    if (id === latest) busy.value = false
  }
}
watch(shortName, () => {
  canImport.value = false
  progress.value = undefined
  search.value = state.value = gap.value = ''
  text.value = ''
  source.value = ''
  preview.value = []
  void request('list')
}, { immediate: true })
</script>

<template>
  <main class="business-page ledger">
    <BusinessHeader title="论文与作者" hint="按稿号核对注册、报告与出版进度" :busy="busy" :error="problem" :archived="archivedPage" @refresh="request('list')" />
    <details v-if="canImport" class="import-panel" :open="!!text">
      <summary>从电子表格导入论文</summary>
      <p>每篇一行，不含表头。按编号、标题、状态、作者邮箱的顺序复制四列。同稿作者按署名顺序用分号分隔，邮箱须已加入本会议。</p>
      <p>状态可填 PENDING、ACCEPTED、REJECTED 或 WITHDRAWN。仅待决议稿可补录最终结果，标题和作者顺序须保持一致。其他变更会暂停整批导入。</p>
      <el-input v-model="source" maxlength="200" placeholder="来源平台或外部批次编号（选填）" :disabled="busy" @input="preview = []" />
      <el-input v-model="text" type="textarea" :rows="4" :disabled="busy"
        placeholder="A-01    Example Paper    ACCEPTED    a@example.org;b@example.org" @input="preview = []" />
      <div class="actions">
        <el-button :disabled="busy || !text.trim()" @click="request('preview')">预览差异</el-button>
        <el-button type="primary" :disabled="busy || !ready" @click="request('confirm')">确认导入</el-button>
      </div>

      <el-table v-if="preview.length" :data="preview" max-height="330">
        <el-table-column prop="paper.number" label="编号" width="120" />
        <el-table-column prop="paper.title" label="标题" />
        <el-table-column label="导入状态"><template #default="{ row }">{{ decisions[row.paper.decision] }}</template></el-table-column>
        <el-table-column prop="status" label="核对结果" />
      </el-table>
    </details>
    <ResultBatches v-if="progress && papers.length" :view="progress" :api="api" :decisions="decisions" @saved="request('list')" />
    <div v-if="counts.size || pendingCount" class="gap-list" aria-label="本会录用稿缺口">
      <strong>全会录用稿</strong>
      <button v-if="pendingCount" type="button" :aria-pressed="gap==='PENDING_REVIEW'"
        @click="gap=gap==='PENDING_REVIEW'?'':'PENDING_REVIEW'; state=''">例外待审 {{ pendingCount }}</button>
      <button v-for="[key,count] in counts" :key="key" type="button" :aria-pressed="gap === key"
        @click="gap = gap === key ? '' : key; state = ''">{{ gapNames[key] }} {{ count }}</button>
    </div>
    <RecordFilters v-if="!problem || papers.length" v-model="search" v-model:state="state" :options="decisions" @reset="gap = ''"
      placeholder="稿号、标题、作者或报告人" :count="filtered.length" :total="papers.length" />
    <el-table v-if="!problem || papers.length" :data="filtered" stripe :empty-text="papers.length ? '没有匹配的论文，请调整筛选' : '暂无论文'">
      <el-table-column v-if="compact" label="稿件与署名" min-width="140">
            <template #default="{row}"><div class="compact-row"><strong>{{ row.number }} · {{ row.title }}</strong><span>{{ decisions[row.decision] }}</span><span>{{ row.authors.join('、') }}</span>
              <el-button v-if="row.decision === 'ACCEPTED'" link type="primary" @click="selected = row.detail">逐稿进度（{{ row.missing.length }} 项待核对）</el-button>
              <el-button v-else-if="row.decision === 'WITHDRAWN'" link type="primary" @click="selected = row.detail">撤稿记录</el-button>
            </div></template>
          </el-table-column>
          <template v-else>
            <el-table-column prop="number" label="编号" width="120" />
        <el-table-column prop="title" label="论文标题" min-width="200" />
        <el-table-column label="状态" width="110"><template #default="{ row }">{{ decisions[row.decision] }}</template></el-table-column>
        <el-table-column label="作者邮箱（按署名排序）" min-width="220">
          <template #default="{ row }">{{ row.authors.join('、') }}</template>
        </el-table-column>
        <el-table-column label="逐稿进度" width="150">
          <template #default="{ row }">
            <el-button v-if="row.decision === 'ACCEPTED'" link type="primary" @click="selected = row.detail">{{ row.missing.length }} 项待核对 ›</el-button>
            <el-button v-else-if="row.decision === 'WITHDRAWN'" link type="primary" @click="selected = row.detail">撤稿记录</el-button>
            <span v-else>—</span>
          </template>
        </el-table-column>
          </template>
          </el-table>
    <PaperProgressDrawer v-if="selected && progress" :row="selected" :view="progress" :api="api"
      @close="selected = undefined" @saved="request('list')" />
  </main>
</template>

<style scoped>
h1 { font-size: 26px; }
.import-panel { padding:16px; border-radius:12px; background:white; border:1px solid #dce5ef }
summary { cursor:pointer; color:#087568; font-weight:600 }
p { color: #52667c; line-height: 1.65; font-size: 14px; }
.actions { margin: 16px 0; }
.gap-list { display:flex; flex-wrap:wrap; align-items:center; gap:8px; margin-top:16px; font-size:14px }
.gap-list button { padding:10px 12px; color:#25506a; background:white; border:1px solid #ccdae4; border-radius:8px; cursor:pointer }
.gap-list button[aria-pressed=true] { background:#087568; color:white; border-color:#087568 }
</style>
