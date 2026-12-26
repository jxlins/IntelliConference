<script setup lang="ts">
import BusinessHeader from './BusinessHeader.vue'
import RecordFilters from './RecordFilters.vue'
import { matches, useCompactTable } from './listView'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getConferenceId } from '../../router/navigation'
import { resolveConferenceId } from '../conference'
import http from '../workflowHttp'

interface Registration {
  name:string; email:string; papers:string[]; amount:number; currency:string
  state:string; receipt:string; revision:number; checkedIn?:string
}
interface Ledger { rows:Registration[]; gaps:{number:string; title:string; emails:string[]}[]; archived:boolean }
const states:Record<string,string> = { PENDING:'待缴费', PAID:'已缴费', FREE:'免费注册', WAIVED:'批准减免', REFUNDED:'已退款' }
const route = useRoute()
const compact = useCompactTable()
const state = ref('')
const key = getConferenceId(route.query)
const api = ref('')
const data = ref<Ledger>()
const tab = ref(route.query.panel === 'gaps' ? 'gaps' : 'people')
const search = ref('')
const busy = ref(false)
const error = ref('')
const form = ref<Registration>()
const links = ref('')
const valid = (r:Registration) => ['FREE','WAIVED','PAID'].includes(r.state)
const gapQuery = ref('')
const gaps = computed(() => (data.value?.gaps || []).filter(r => matches(gapQuery.value,r.number,r.title,...r.emails)))
const attendance = ref('')
const waiting = computed(() => data.value?.rows.filter(row => valid(row) && !row.checkedIn).length || 0)
const confirming = ref(false)
function showWaiting() {
  tab.value = 'people'
  search.value = state.value = ''
  attendance.value = 'waiting'
}
async function checkIn(row:Registration) {
  const ledger = data.value
  if (!ledger || ledger.archived || row.checkedIn || !valid(row) || busy.value || confirming.value) return
  confirming.value = true
  try {
    const ok = await ElMessageBox.confirm(`${row.name} · ${row.email} · ${states[row.state]}`,
      '核对到场人员 · ' + key, {confirmButtonText:'确认签到',cancelButtonText:'返回名单'}).catch(()=>false)
    if (ok && ledger === data.value && getConferenceId(route.query) === key && route.name === 'Registration') await save(row.email)
  } finally { confirming.value = false }
}
const filtered = computed(() => (data.value?.rows || []).filter(r =>
  (!state.value || r.state === state.value) && (!attendance.value || (attendance.value === 'in' ? !!r.checkedIn : valid(r) && !r.checkedIn))
  && matches(search.value,r.name,r.email,r.receipt,...r.papers)))
function checkLabel(row:Registration) {
  return row.checkedIn ? '已签到' : valid(row) ? '签到' : '报名未生效'
}
const totals = computed(() => {
  const sums = new Map<string,number>()
  for (const r of data.value?.rows || []) if (r.state === 'PAID') {
    sums.set(r.currency, (sums.get(r.currency) || 0) + Math.round(r.amount * 100))
  }
  return Array.from(sums)
})
function edit(row?:Registration) {
  form.value = row ? {...row} : { email:'',name:'',state:'PENDING',papers:[],currency:'CNY',amount:0,receipt:'',revision:0 }
  links.value = form.value.papers.join(';')
}
async function load() {
  busy.value = true
  error.value = ''
  data.value = undefined
  try {
    api.value = `/api/conferences/${await resolveConferenceId(key)}/registration`
    data.value = (await http.get(api.value)).data.data
  } catch(e:any) { error.value = e.response?.data?.message || e.message }
  finally { busy.value = false }
}
async function save(email?:string) {
  if (busy.value) return
  busy.value = true
  try {
    if (email) await http.post(api.value + '/check-in',null,{params:{email}})
    else await http.post(api.value,{...form.value,papers:links.value.split(/[;；]/).map(n => n.trim()).filter(Boolean)})
    ElMessage.success(email ? '签到成功' : '注册记录已更新')
    form.value = undefined
    await load()
  } catch(e:any) { ElMessage.error(e.response?.data?.message || e.message) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <main class="business-page reg" v-loading="busy">
    <BusinessHeader title="注册与签到" hint="核对报名、缴费和签到情况" :archived="data?.archived" :busy="busy" :error="error" @refresh="load">
      <el-button v-if="data && !data.archived" type="primary" @click="edit()">登记报名</el-button>
    </BusinessHeader>
    <template v-if="data">
      <section>
        <span>有效报名 <b>{{ data.rows.filter(valid).length }}</b></span>
        <span>已签到 <b>{{ data.rows.filter(r => r.checkedIn).length }}</b></span>
        <button v-if="!data.archived" class="waiting" @click="showWaiting">待签到 {{ waiting }} 人 →</button>
        <span>待核对录用稿 <b>{{ data.gaps.length }}</b></span>
        <span v-for="[currency,amount] in totals" :key="currency">实收 {{ currency }} <b>{{ (amount/100).toFixed(2) }}</b></span>
      </section>
      <el-tabs v-model="tab">
        <el-tab-pane label="报名与缴费" name="people">
          <RecordFilters v-model="search" v-model:state="state" :options="states" label="全部缴费状态"
            placeholder="姓名、邮箱、论文或凭据编号" :count="filtered.length" :total="data.rows.length" @reset="attendance = ''">
            <el-select v-model="attendance" clearable placeholder="全部签到状态" aria-label="签到状态">
              <el-option value="in" label="已签到" /><el-option value="waiting" label="有效报名未签到" />
            </el-select>
          </RecordFilters>
          <el-table :data="filtered" stripe :empty-text="data.rows.length ? '没有匹配的报名，请调整筛选' : '尚无报名记录'">
            <el-table-column v-if="compact" label="报名与签到" min-width="140">
            <template #default="{row}"><div class="compact-row"><strong>{{ row.name }} · {{ states[row.state] }}</strong><span>{{ row.email }}</span>
              <span>{{ row.papers.join('、') || '听众' }} · {{ row.currency }} {{ row.amount }}</span><span>{{ row.checkedIn || '未签到' }}</span></div></template>
          </el-table-column>
          <template v-else>
            <el-table-column prop="name" label="姓名" width="120" />
              <el-table-column prop="email" label="邮箱" min-width="190" />
              <el-table-column label="论文" min-width="100"><template #default="{row}">{{ row.papers.join('、') || '听众' }}</template></el-table-column>
              <el-table-column label="费用" min-width="165"><template #default="{row}">{{ states[row.state] }} · {{ row.currency }} {{ row.amount }}</template></el-table-column>
              <el-table-column label="签到时间" min-width="155"><template #default="{row}">{{ row.checkedIn || '未签到' }}</template></el-table-column>
          </template>
          <el-table-column v-if="!data.archived" fixed="right" width="134"><template #default="{row}">
              <el-button link type="primary" @click="edit(row)">编辑</el-button>
              <el-button link :disabled="!valid(row) || !!row.checkedIn || busy || confirming" @click="checkIn(row)">{{ checkLabel(row) }}</el-button>
            </template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="录用稿注册缺口" name="gaps">
          <p>仅核对已导入的录用稿。有效报名已覆盖或本版注册例外已获批准的稿件会移出名单。例外不会生成缴费和签到记录。</p>
          <RecordFilters v-model="gapQuery" placeholder="论文编号、标题或作者邮箱" :count="gaps.length" :total="data.gaps.length" />
          <el-table :data="gaps" :empty-text="data.gaps.length ? '没有匹配的论文' : '未发现缺口，请确认录用名单已导入'">
            <el-table-column prop="number" label="编号" :width="compact ? 70 : 120" />
            <el-table-column prop="title" label="论文标题" />
            <el-table-column label="可联系作者"><template #default="{row}">{{ row.emails.join('、') || '请核对名册' }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </template>
    <el-drawer :model-value="!!form" title="报名与费用登记" size="min(470px,100vw)" @close="form=undefined">
      <el-form v-if="form" label-position="top">
        <el-form-item label="姓名"><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="form.email" :disabled="form.revision>0" /></el-form-item>
        <el-form-item label="关联录用论文"><el-input v-model="links" placeholder="听众留空，多篇用分号分隔" /></el-form-item>
        <el-form-item label="缴费状态"><el-select v-model="form.state"><el-option v-for="(name,k) in states" :key="k" :value="k" :label="name" /></el-select></el-form-item>
        <el-form-item label="金额及币种"><el-input-number v-model="form.amount" :min="0" :precision="2" /><el-input v-model="form.currency" maxlength="3" style="width:88px;margin-left:10px" /></el-form-item>
        <el-form-item label="凭据编号或减免批准依据"><el-input v-model="form.receipt" maxlength="300" /></el-form-item>
        <el-button type="primary" :disabled="busy || !form.name.trim() || !form.email.trim()" @click="save()">保存</el-button>
      </el-form>
    </el-drawer>
  </main>
</template>
<style scoped>
header,section{display:flex;flex-wrap:wrap;gap:16px;align-items:center;justify-content:space-between;margin-bottom:20px}
section{padding:22px;background:#143b54;color:white;border-radius:12px}
b{font-size:22px;margin-left:6px}
h1{margin:6px 0;font-size:26px}
.waiting { min-height:44px; background:#ffda91; color:#132b49; font-weight:600; border:0; padding:10px 14px; border-radius:10px; cursor:pointer }
@media(max-width:760px) {
  section { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px; padding:14px; font-size:14px }
  section b { font-size:18px }
  .reg :deep(.el-table .el-button) { min-height:44px }
  .reg :deep(input) { font-size:16px }
}
</style>
