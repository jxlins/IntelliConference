<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { conferenceLocation, getConferenceId } from '../../router/navigation'
import { resolveConference } from '../conference'
import http from '../workflowHttp'

interface Entry {
  kind: string; ref: string; label: string; state: string; contact: string; room: string
  start: string | null; end: string | null; currency: string; amount: number; memo: string; revision: number
}
const categories: Record<string,string> = {
  BUDGET:'预算', EXPENSE:'支出', VENUE:'场地合同', GUEST:'嘉宾', SPONSOR:'赞助',
  RESULT:'外部结果交接', DELIVERY:'交付与归档',
}
const states: Record<string,string> = { OPEN:'待处理', CONFIRMED:'已确认', CANCELLED:'已取消' }
const route = useRoute()
const router = useRouter()
const key = getConferenceId(route.query)
const kind = ref(Object.keys(categories).includes(String(route.query.kind)) ? String(route.query.kind) : 'BUDGET')
const allowed = ref<string[]>([])
const owner = ref(false)
const archived = ref(false)
const endpoint = ref('')
const rows = ref<Entry[]>([])
const visible = computed(() => rows.value.filter(e => e.kind === kind.value))
const editing = ref<Entry>()
const busy = ref(false)
const error = ref('')
const search = ref('')
const filtered = computed(() => visible.value.filter(e => [e.ref,e.label,e.contact,e.room].join(' ').toLowerCase().includes(search.value.toLowerCase())))
const totals = computed(() => {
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
  editing.value = undefined
  try {
    const context = await resolveConference(key)
    allowed.value = context.access?.operations ?? []
    owner.value = !!context.access?.owner
    archived.value = context.archived
    if (!allowed.value.length) throw new Error('无权访问会务台账')
    if (!allowed.value.includes(kind.value)) kind.value = allowed.value[0]!
    endpoint.value = `/api/conferences/${context.id}/operations`
    rows.value = (await http.get(endpoint.value)).data.data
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
  <main class="records" v-loading="busy">
    <header><div><small>{{ key }}</small><h1>会务台账</h1></div>
      <el-button @click="router.push(conferenceLocation('Dashboard',key,{resumeTask:route.query.fromTask}))">返回工作台</el-button>
    </header>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <template v-else>
      <section v-for="[currency,sum] in totals" :key="currency">
        <strong>{{ currency }} · 已确认</strong>
        <span v-for="type in ['BUDGET','EXPENSE','SPONSOR']" :key="type">{{ categories[type] }} {{ ((sum[type] || 0)/100).toFixed(2) }}</span>
        <span>剩余预算 {{ (((sum.BUDGET||0)-(sum.EXPENSE||0))/100).toFixed(2) }}</span>
      </section>
      <el-tabs v-model="kind" @tab-change="search = ''">
        <el-tab-pane v-for="k in allowed" :key="k" :label="categories[k]" :name="k" />
      </el-tabs>
      <header>
        <el-input v-model="search" clearable placeholder="查找编号、名称或对接人" style="max-width:320px" />
        <div><el-button @click="refresh">刷新</el-button><el-button v-if="!archived" type="primary" @click="create">新增{{ categories[kind] }}</el-button></div>
      </header>
      <el-table :data="filtered" stripe empty-text="暂无记录">
        <el-table-column label="编号" prop="ref" width="130" />
        <el-table-column label="名称" prop="label" min-width="160" />
        <el-table-column label="对接人" prop="contact" min-width="135" />
        <el-table-column v-if="owner" label="金额" width="140"><template #default="{row}">{{ row.currency }} {{ row.amount }}</template></el-table-column>
        <el-table-column label="状态" width="100"><template #default="{row}">{{ states[row.state] }}</template></el-table-column>
        <el-table-column label="依据与备注" prop="memo" min-width="180" show-overflow-tooltip />
        <el-table-column v-if="!archived" fixed="right" width="80"><template #default="{row}"><el-button link type="primary" @click="editing={...row}">编辑</el-button></template></el-table-column>
      </el-table>
      <p>台账用于核对办理依据。需关联台账的任务至少应有一项确认记录，且同类待处理项全部办结。</p>
    </template>
    <el-drawer :model-value="!!editing" :title="categories[kind]" size="min(480px,100vw)" @close="editing=undefined">
      <el-form v-if="editing" label-position="top">
        <el-form-item label="唯一编号"><el-input v-model="editing.ref" :disabled="editing.revision>0" /></el-form-item>
        <el-form-item label="名称 / 事项"><el-input v-model="editing.label" /></el-form-item>
        <el-form-item label="对接人"><el-input v-model="editing.contact" /></el-form-item>
        <el-form-item label="地点 / 链接"><el-input v-model="editing.room" /></el-form-item>
        <el-form-item v-if="owner" label="金额与币种">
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
.records{max-width:1180px;margin:28px auto;padding:0 22px;color:#16354d}
header,section{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:16px;margin:16px 0}
section{padding:20px;background:#153c55;color:white;border-radius:12px}
h1{font-size:26px;margin:6px 0}
p,small{color:#506779;font-size:14px}
</style>
