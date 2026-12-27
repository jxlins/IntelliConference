<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'
import { items, kinds, exceptionKinds, type ExceptionKind, type Kind, type Progress, type ProgressRow } from './paperProgress'
import PaperExceptionForm from './PaperExceptionForm.vue'

const props = defineProps<{ row:ProgressRow; view:Progress; api:string }>()
const emit = defineEmits<{close:[]; saved:[]}>()
const version = computed(() => props.view.batches?.[0]?.version ?? 0)
const canChange = computed(() => props.view.exceptionsEnabled && props.row.paper.decision === 'ACCEPTED')
const available = computed(() => {
  if (!canChange.value) return []
  const options:ExceptionKind[] = []
  if (props.view.owner && !props.row.covered) options.push('REGISTRATION')
  if (props.view.editable) {
    if (!props.row.marks.FINAL?.confirmed) options.push('FINAL')
    if (!props.row.marks.RIGHTS?.confirmed) options.push('RIGHTS')
    if (!props.row.marks.DELIVERY?.confirmed) options.push('DELIVERY')
  }
  return options.filter(kind => !props.row.exceptions?.some(e => e.kind===kind && !e.closeNote && e.decision!=='REJECTED'))
})
const decisions = {PENDING:'待审批',APPROVED:'已批准',REJECTED:'已驳回'}
const payments:Record<string,string> = {PAID:'已缴费', FREE:'免费', WAIVED:'已减免', PENDING:'待缴费', REFUNDED:'已退款'}
const outcomes:Record<string,string> = {PLANNED:'待报告', PRESENTED:'本人报告', SUBSTITUTE:'代讲', ABSENT:'缺席'}
const editing = ref<Kind>()
const evidence = ref('')
const busy = ref(false)
const error = ref('')
const reason = ref('')
const confirmNumber = ref('')
const withdrawalError = ref('')
interface Impact { version:number; slots:string[]; registrations:number; actualReports:number; exceptions:number; publicationReceipts:number; delivered:boolean }
const impact=ref<Impact>()
async function inspectWithdrawal() {
  busy.value=true
  impact.value=undefined
  withdrawalError.value=''
  try {
    const response=await http.get(props.api+'/withdraw-impact',{params:{number:props.row.paper.number}})
    if (response.data.data?.version!==version.value) throw new Error('名单版本已变更，请关闭详情并刷新')
    impact.value=response.data.data
  } catch(e:any) { withdrawalError.value=e.response?.data?.message || e.message || '核对失败' }
  finally { busy.value=false }
}
async function withdraw() {
  const number = props.row.paper.number
  if (busy.value || !impact.value || confirmNumber.value !== number || !reason.value.trim()) return
  busy.value = true
  withdrawalError.value = ''
  try {
    await http.post(props.api+'/withdraw',{number,version:version.value,reason:reason.value.trim(),expectedImpact:impact.value})
    ElMessage.success('撤稿已登记，请重新签收名单并核对场次变更和费用')
    emit('saved')
  } catch (e:any) {
    impact.value=undefined
    withdrawalError.value = e.response?.data?.message || '撤稿结果未确认，请刷新核对名单后再操作'
  } finally { busy.value = false }
}
function edit(kind:Kind) {
  editing.value = kind
  evidence.value = ''
  error.value = ''
}
async function save(kind:Kind) {
  if (busy.value || !evidence.value.trim()) return
  const previous = props.row.marks[kind]
  busy.value = true
  error.value = ''
  try {
    await http.post(props.api + '/progress', {
      number:props.row.paper.number,kind,confirmed:!previous?.confirmed,
      revision:previous?.revision ?? 0,evidence:evidence.value.trim(),
    })
    ElMessage.success('已记录' + items[kind] + '状态')
    emit('saved')
  } catch (e:any) {
    error.value = e.response?.data?.message || e.message || '登记失败，请刷新核对'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <el-drawer :model-value="true" title="逐稿进度" size="min(100%, 540px)" :before-close="() => { if (!busy) emit('close') }">
    <article class="progress-detail">
      <h2>{{ row.paper.number }} · {{ row.paper.title }}</h2>
      <p>署名顺序 · {{ row.paper.authors.join('、') || '缺少本会作者' }}</p>
      <p v-if="row.paper.decision === 'WITHDRAWN'">本稿已撤回，不再计入注册与出版缺口。既有报告和出版记录仅供核对。</p>
      <section v-else>
        <h3>作者注册</h3>
        <p>{{ row.covered ? '已有有效注册' : '尚无有效注册' }}</p>
        <p v-for="entry in row.registrations" :key="entry.email">
          {{ entry.email }} · {{ payments[entry.state] }} · {{ entry.checkedIn ? '已签到' : '无有效签到' }}
        </p>
      </section>
      <section>
        <h3>议程与报告</h3>
        <p v-if="!row.slots.length">暂无有效场次</p>
        <div v-for="slot in row.slots" :key="slot.number">
          <p>{{ slot.number }} · {{ slot.room }} · {{ outcomes[slot.outcome] }}</p>
          <p>计划报告人 · {{ slot.speaker }} <span v-if="slot.speakerCheckedIn != null">· {{ slot.speakerCheckedIn ? '已签到' : '无有效签到' }}</span></p>
          <p v-if="slot.presenter">实际报告人 · {{ slot.presenter }} <span v-if="slot.presenterCheckedIn != null">· {{ slot.presenterCheckedIn ? '已签到' : '无有效签到' }}</span></p>
        </div>
      </section>
      <section>
        <h3>出版材料与交付</h3>
        <p v-if="view.publication !== 'ENABLED'">{{ view.publication === 'UNKNOWN' ? '未配置办会方案' : '当前方案未启用论文出版' }}，仅展示历史记录。</p>
        <p v-else-if="view.editable && row.paper.decision === 'ACCEPTED'">请按实际收件或交付情况登记，仅填写凭据编号。更正时保留历史版本。</p>
        <template v-for="kind in kinds" :key="kind">
          <div v-if="(view.publication === 'ENABLED' && row.paper.decision === 'ACCEPTED') || row.marks[kind]" class="mark">
            <div class="line">
              <strong>{{ items[kind] }}</strong>
              <span>{{ row.marks[kind]?.confirmed ? '已确认' : '待确认' }}</span>
              <el-button v-if="view.editable && row.paper.decision === 'ACCEPTED'" :disabled="busy" text type="primary" @click="edit(kind)">
                {{ row.marks[kind]?.confirmed ? '撤回确认' : '登记' + items[kind] }}
              </el-button>
            </div>
            <p v-if="row.marks[kind]?.evidence">第 {{ row.marks[kind]?.revision }} 版 · {{ row.marks[kind]?.evidence }}</p>
            <form v-if="editing === kind" @submit.prevent="save(kind)">
              <el-input v-model="evidence" :disabled="busy" maxlength="300" :placeholder="row.marks[kind]?.confirmed ? '填写撤回原因' : '填写凭据编号'" />
              <p v-if="error" role="alert">{{ error }}</p>
              <el-button :disabled="busy" @click="editing = undefined">取消</el-button>
              <el-button type="primary" native-type="submit" :loading="busy" :disabled="!evidence.trim()">保存记录</el-button>
            </form>
          </div>
        </template>
      </section>
      <section v-if="row.exceptions?.length || available.length" class="exceptions">
        <h3>逐稿例外</h3>
        <p>批准仅适用于本版名单的指定项目。实际收件、缴费与签到状态单独记录。</p>
        <div v-for="entry in row.exceptions" :key="entry.id" class="mark">
          <strong>{{ exceptionKinds[entry.kind] }} · 第 {{ entry.version }} 版 · {{ decisions[entry.decision] }}</strong>
          <p v-if="entry.basis">申请人 {{ entry.applicant }} · {{ entry.basis }}</p>
          <p v-if="entry.reviewNote">审批人 {{ entry.reviewer }} · {{ entry.reviewNote }}</p>
          <p v-if="entry.closeNote">已失效 · {{ entry.closeNote }}</p>
          <PaperExceptionForm v-if="canChange && entry.mayReview && !entry.closeNote && entry.decision!=='REJECTED'
            && (entry.kind==='REGISTRATION' || view.publication==='ENABLED')"
            :api="api" :entry="entry" :kind="entry.kind" :numbers="[row.paper.number]" :version="version" @saved="emit('saved')" />
        </div>
        <PaperExceptionForm v-for="kind in available" :key="kind" :kind="kind" :numbers="[row.paper.number]"
          :api="api" :version="version" @saved="emit('saved')" />
      </section>
      <details v-if="view.canWithdraw && row.paper.decision === 'ACCEPTED'" class="withdraw">
        <summary>办理录用后撤稿</summary>
        <p>撤稿后无法在此恢复。将解除本稿的注册关联、取消未执行的场次并要求重新签收全会名单。不会自动退款或发信。</p>
        <p v-if="row.slots.length">请到议程页核对场次变更并通知相关人员。已登记的实际报告将保留。</p>
        <el-button :disabled="busy" @click="inspectWithdrawal">核对撤稿影响</el-button>
        <div v-if="impact" class="impact">
          <p>解除 {{ impact.registrations }} 条注册关联，保留 {{ impact.actualReports }} 条现场结果。取消场次 · {{ impact.slots.join('、') || '无' }}</p>
          <p>全会 {{ impact.exceptions }} 条待审或已批准例外将失效，{{ impact.publicationReceipts }} 条出版回执将回到待办。</p>
          <p v-if="impact.delivered">本稿已有出版交付记录，请另行联系出版方更正。</p>
        </div>
        <form @submit.prevent="withdraw">
          <el-input v-model="reason" maxlength="180" placeholder="撤稿依据（对论文台账读者可见）" :disabled="busy" />
          <el-input v-model="confirmNumber" placeholder="再次输入本稿编号确认" :disabled="busy" />
          <p v-if="withdrawalError" role="alert">{{ withdrawalError }}</p>
          <el-button type="danger" native-type="submit" :loading="busy"
            :disabled="!impact || confirmNumber !== row.paper.number || !reason.trim()">确认撤稿</el-button>
        </form>
      </details>
    </article>
  </el-drawer>
</template>

<style scoped>
.progress-detail { color:#203c53; overflow-wrap:anywhere; font-size:14px; line-height:1.65 }
h2 { font-size:18px; margin:0 }
h3 { margin:0; font-size:16px }
p { margin:6px 0; color:#52667c }
section { border-top:1px solid #dce5ef; margin-top:16px; padding-top:16px }
.mark { background:#f3f7fa; margin:10px 0; padding:10px 14px; border-radius:8px }
.line { display:flex; align-items:center; gap:10px; flex-wrap:wrap }
.line button { margin-left:auto; min-height:40px }
form .el-input { margin-bottom:10px }
[role=alert] { color:#a33619 }
.withdraw { border-top:1px solid #ead6cf; margin-top:20px; padding:14px 0 }
.withdraw summary { color:#a33619; cursor:pointer; font-weight:600 }
</style>
