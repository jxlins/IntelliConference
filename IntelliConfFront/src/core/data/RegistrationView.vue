<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { conferenceLocation, getConferenceId } from '../../router/navigation'
import { resolveConferenceId } from '../conference'
import http from '../workflowHttp'

interface Registration {
  name:string; email:string; papers:string[]; amount:number; currency:string
  state:string; receipt:string; revision:number; checkedIn?:string
}
interface Ledger { rows:Registration[]; gaps:{number:string; title:string; emails:string[]}[]; archived:boolean }
const states:Record<string,string> = { PENDING:'待缴费', PAID:'已缴费', FREE:'免费注册', WAIVED:'批准减免', REFUNDED:'已退款' }
const route = useRoute()
const router = useRouter()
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
const filtered = computed(() => data.value?.rows.filter(r =>
  [r.email,r.name,...r.papers].join(' ').toLowerCase().includes(search.value.toLowerCase().trim())))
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
  <main class="reg" v-loading="busy">
    <header>
      <div><small>{{ key }} · 参会管理</small><h1>注册与签到</h1></div>
      <div>
        <el-button @click="router.push(conferenceLocation('Dashboard',key,{resumeTask:route.query.fromTask}))">返回工作台</el-button>
        <el-button @click="load">刷新</el-button>
        <el-button v-if="data && !data.archived" type="primary" @click="edit()">登记报名</el-button>
      </div>
    </header>
    <el-alert v-if="error" :title="error" type="error" />
    <template v-if="data">
      <section>
        <span>有效报名 <b>{{ data.rows.filter(valid).length }}</b></span>
        <span>已签到 <b>{{ data.rows.filter(r => r.checkedIn).length }}</b></span>
        <span>未覆盖录用稿 <b>{{ data.gaps.length }}</b></span>
        <span v-for="[currency,amount] in totals" :key="currency">实收 {{ currency }} <b>{{ (amount/100).toFixed(2) }}</b></span>
      </section>
      <el-tabs v-model="tab">
        <el-tab-pane label="报名与缴费" name="people">
          <el-input v-model="search" clearable placeholder="按姓名、邮箱或论文编号搜索" style="max-width:380px;margin-bottom:14px" />
          <el-table :data="filtered" stripe empty-text="尚无匹配的报名记录">
            <el-table-column prop="name" label="姓名" width="120" />
            <el-table-column prop="email" label="邮箱" min-width="190" />
            <el-table-column label="论文" min-width="100"><template #default="{row}">{{ row.papers.join('、') || '听众' }}</template></el-table-column>
            <el-table-column label="费用" min-width="165"><template #default="{row}">{{ states[row.state] }} · {{ row.currency }} {{ row.amount }}</template></el-table-column>
            <el-table-column label="签到时间" prop="checkedIn" min-width="155" />
            <el-table-column v-if="!data.archived" fixed="right" width="134"><template #default="{row}">
              <el-button link type="primary" @click="edit(row)">编辑</el-button>
              <el-button link :disabled="!valid(row) || !!row.checkedIn || busy" @click="save(row.email)">签到</el-button>
            </template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane label="录用稿注册缺口" name="gaps">
          <p>仅核对已导入的录用稿。至少一名署名作者的有效报名关联该稿件后移出名单。</p>
          <el-table :data="data.gaps" empty-text="未发现缺口，请确认录用名单已导入">
            <el-table-column prop="number" label="编号" width="120" />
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
.reg{max-width:1180px;margin:32px auto;padding:0 20px;color:#153853}
header,section{display:flex;flex-wrap:wrap;gap:16px;align-items:center;justify-content:space-between;margin-bottom:20px}
section{padding:22px;background:#143b54;color:white;border-radius:12px}
b{font-size:22px;margin-left:6px}
h1{margin:6px 0;font-size:26px}
</style>
