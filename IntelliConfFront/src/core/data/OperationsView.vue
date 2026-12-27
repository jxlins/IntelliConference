<script setup lang="ts">
import BusinessHeader from './BusinessHeader.vue'
import RecordFilters from './RecordFilters.vue'
import { matches, useCompactTable } from './listView'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getConferenceId } from '../../router/navigation'
import { resolveConference } from '../conference'
import http from '../workflowHttp'

interface Entry {
  kind: string; ref: string; label: string; state: string; contact: string; room: string
  start: string | null; end: string | null; currency: string; amount: number; memo: string; revision: number
}
const categories: Record<string,string> = {
  BUDGET:'预算', EXPENSE:'支出', VENUE:'场地合同', GUEST:'嘉宾', SPONSOR:'赞助',
  RESULT:'外部结果交接', DELIVERY:'归档交接', CERTIFICATE:'证明发放', PUBLICATION:'出版交付',
  FINANCE_CLOSE:'财务结算', FIELD_REVIEW:'现场遗留',
}
const states: Record<string,string> = { OPEN:'待处理', CONFIRMED:'已确认', CANCELLED:'已取消' }
const route = useRoute()
const compact = useCompactTable()
const state = ref('')
const key = getConferenceId(route.query)
const kind = ref(Object.keys(categories).includes(String(route.query.kind)) ? String(route.query.kind) : 'BUDGET')
const allowed = ref<string[]>([])
const owner = ref(false)
const archived = ref(false)
const endpoint = ref('')
const rows = ref<Entry[]>([])
interface Check {kind:string; label:string; confirmed:number; pending:number; problems:string[]}
const checks = ref<Check[]>([])
const visible = computed(() => rows.value.filter(e => e.kind === kind.value))
const editing = ref<Entry>()
const busy = ref(false)
const error = ref('')
const search = ref('')
const filtered = computed(() => visible.value.filter(e => (!state.value || state.value === e.state)
  && matches(search.value,e.ref,e.label,e.contact,e.room,e.memo)))
const totals = computed(() => {
  if (!owner.value) return []
  const sums = new Map<string,Record<string,number>>()
  for (const e of rows.value) {
    if (e.state !== 'CONFIRMED' || !['BUDGET','EXPENSE','SPONSOR'].includes(e.kind)) continue
    const total = sums.get(e.currency) || {}
    total[e.kind] = (total[e.kind] || 0) + Math.round(e.amount * 100)
    sums.set(e.currency,total)
  }
  return Array.from(sums)
})
function create() {
  editing.value = { kind:kind.value,ref:'',label:'',state:'OPEN',contact:'',room:'',start:null,end:null,currency:'CNY',amount:0,memo:'',revision:0 }
}
async function refresh() {
  busy.value = true
  error.value = ''
  rows.value = []
  checks.value = []
  editing.value = undefined
  try {
    const context = await resolveConference(key)
    allowed.value = context.access?.operations ?? []
    owner.value = !!context.access?.owner
    archived.value = context.archived
    if (!allowed.value.length) throw new Error('无权访问会务台账')
    if (!allowed.value.includes(kind.value)) kind.value = allowed.value[0]!
    endpoint.value = `/api/conferences/${context.id}/operations`
    const entries: Entry[] = (await http.get(endpoint.value)).data.data
    rows.value = entries.filter(row => allowed.value.includes(row.kind))
    if (allowed.value.some(k=>['FINANCE_CLOSE','PUBLICATION','CERTIFICATE','DELIVERY'].includes(k))) {
      checks.value = (await http.get(endpoint.value+'/delivery')).data.data
        .filter((row:Check)=>allowed.value.includes(row.kind))
    }
  } catch(e:any) { error.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
}
async function persist() {
  if (!editing.value) return
  busy.value = true
  try {
    await http.post(endpoint.value,editing.value)
    editing.value = undefined
    ElMessage.success('已保存台账记录')
    await refresh()
  } catch(e:any) { ElMessage.error(e.response?.data?.message || e.message) }
  finally { busy.value = false }
}
onMounted(refresh)
</script>

<template>
  <main class="business-page records" v-loading="busy">
    <BusinessHeader title="会务台账" hint="按类别核对负责人、办理状态和依据" :busy="busy" :error="error" :archived="archived" @refresh="refresh">
      <el-button v-if="!archived && !error && allowed.includes(kind)" type="primary" @click="create">新增{{ categories[kind] }}</el-button>
    </BusinessHeader>
    <template v-if="!error && allowed.length">
      <section v-for="[currency,sum] in totals" :key="currency">
        <strong>{{ currency }} · 已确认</strong>
        <span v-for="type in ['BUDGET','EXPENSE','SPONSOR']" :key="type">{{ categories[type] }} {{ ((sum[type] || 0)/100).toFixed(2) }}</span>
        <span>剩余预算 {{ (((sum.BUDGET||0)-(sum.EXPENSE||0))/100).toFixed(2) }}</span>
      </section>
      <div v-if="checks.length" class="receipts">
        <h3>会后交付核对</h3>
        <button v-for="check in checks" :key="check.kind" type="button" :aria-pressed="kind===check.kind"
          @click="kind=check.kind; search=state=''">
          <strong>{{ check.label }}</strong> · 已确认 {{ check.confirmed }} · 待办 {{ check.pending }}
          <span v-if="!check.problems.length">本项已核对</span>
          <span v-for="issue in check.problems" :key="issue" class="issue">{{ issue }}</span>
        </button>
      </div>
      <el-tabs v-model="kind" @tab-change="search = state = ''">
        <el-tab-pane v-for="k in allowed" :key="k" :label="categories[k]" :name="k" />
      </el-tabs>
      <p v-if="kind==='FIELD_REVIEW'">优先由当班主管处理异常或由接班人签收。班次已结束时，核实处置结果后按 FIELD-事件编号补录依据，原始现场记录保留。</p>
      <p v-if="kind==='PUBLICATION'">在论文与作者核对每篇录用稿的交付凭据或获批例外，再登记出版批次回执。</p>
      <p v-if="kind==='CERTIFICATE'">从议程与现场核对签到、实际报告和代讲例外，再登记证明发放回执。</p>
      <p v-if="kind==='FINANCE_CLOSE'">登记财务结算回执编号和核对依据，避免在说明中填写个人账户信息。</p>
      <p v-if="kind === 'RESULT'">请在「论文与作者」签收最新版本，签收后会自动生成只读回执。手工新增记录仅用于补充说明，不能代替名单签收。</p>
      <RecordFilters v-model="search" v-model:state="state" :options="states"
        placeholder="编号、名称、对接人、地点或备注" :count="filtered.length" :total="visible.length" />
      <el-table :data="filtered" stripe :empty-text="visible.length ? '没有匹配的记录，请调整筛选' : '此类别暂无记录'">
        <el-table-column v-if="compact" label="事项与进度" min-width="140">
            <template #default="{row}"><div class="compact-row"><strong>{{ row.label }} · {{ states[row.state] }}</strong><span>{{ row.ref }} · {{ row.contact }}</span>
              <span v-if="row.room">{{ row.room }}</span><span v-if="owner">{{ row.currency }} {{ row.amount }}</span><span>{{ row.memo }}</span></div></template>
          </el-table-column>
          <template v-else>
            <el-table-column label="编号" prop="ref" width="130" />
          <el-table-column label="名称" prop="label" min-width="160" />
          <el-table-column label="对接人" prop="contact" min-width="135" />
          <el-table-column v-if="owner" label="金额" width="140"><template #default="{row}">{{ row.currency }} {{ row.amount }}</template></el-table-column>
          <el-table-column label="状态" width="100"><template #default="{row}">{{ states[row.state] }}</template></el-table-column>
          <el-table-column label="依据与备注" prop="memo" min-width="180" show-overflow-tooltip />
          </template>
          <el-table-column v-if="!archived" fixed="right" width="80"><template #default="{row}"><el-button link type="primary" @click="editing={...row}">编辑</el-button></template></el-table-column>
      </el-table>
      <p>台账用于核对办理依据。需关联台账的任务至少应有一项确认记录，且同类待处理项全部办结。</p>
    </template>
    <el-drawer :model-value="!!editing" :title="categories[kind]" size="min(480px,100vw)" @close="editing=undefined">
      <el-form v-if="editing" label-position="top">
        <el-form-item label="唯一编号"><el-input v-model="editing.ref" :disabled="editing.revision>0" /></el-form-item>
        <el-form-item label="名称 / 事项"><el-input v-model="editing.label" /></el-form-item>
        <el-form-item label="对接人"><el-input v-model="editing.contact" /></el-form-item>
        <el-form-item :label="kind==='VENUE'?'会场名称（与议程、排班保持一致）':'地点 / 链接'"><el-input v-model="editing.room" /></el-form-item>
        <el-form-item v-if="owner && ['BUDGET','EXPENSE','SPONSOR'].includes(kind)" label="金额与币种">
          <el-input-number v-model="editing.amount" :precision="2" :min="0" />
          <el-input v-model="editing.currency" maxlength="3" style="width:90px;margin-left:12px" />
        </el-form-item>
        <el-form-item label="状态"><el-radio-group v-model="editing.state"><el-radio-button v-for="(name,k) in states" :key="k" :value="k">{{ name }}</el-radio-button></el-radio-group></el-form-item>
        <el-form-item label="核对依据、回执或跟进说明"><el-input v-model="editing.memo" type="textarea" :rows="4" maxlength="1500" /></el-form-item>
        <el-button type="primary" :disabled="busy || !editing.ref.trim() || !editing.label.trim()" @click="persist">保存记录</el-button>
      </el-form>
    </el-drawer>
  </main>
</template>
<style scoped>
.receipts { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(230px,100%),1fr)); gap:8px; margin-bottom:16px }
.receipts h3 { grid-column:1/-1; margin:0; font-size:16px }
.receipts button { padding:14px; background:white; color:#254459; border:1px solid #dce5ef; border-radius:10px; text-align:left; cursor:pointer; overflow-wrap:anywhere }
.receipts button[aria-pressed=true] { border-color:#087568; background:#f2faf9 }
.receipts span { display:block; margin-top:6px; color:#087568 }
.receipts .issue { color:#994019 }
header,section{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:16px;margin:16px 0}
section{padding:20px;background:#153c55;color:white;border-radius:12px}
h1{font-size:26px;margin:6px 0}
p,small{color:#506779;font-size:14px}
</style>
