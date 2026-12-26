<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'
import { items, kinds, type Kind, type Progress, type ProgressRow } from './paperProgress'

const props = defineProps<{ row:ProgressRow; view:Progress; api:string }>()
const emit = defineEmits<{close:[]; saved:[]}>()
const payments:Record<string,string> = {PAID:'已缴费', FREE:'免费', WAIVED:'已减免', PENDING:'待缴费', REFUNDED:'已退款'}
const outcomes:Record<string,string> = {PLANNED:'待报告', PRESENTED:'本人报告', SUBSTITUTE:'代讲', ABSENT:'缺席'}
const editing = ref<Kind>()
const evidence = ref('')
const busy = ref(false)
const error = ref('')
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
      <section>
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
        <p v-else-if="view.editable">请按实际收件或交付情况登记，仅填写凭据编号。更正时保留历史版本。</p>
        <template v-for="kind in kinds" :key="kind">
          <div v-if="view.publication === 'ENABLED' || row.marks[kind]" class="mark">
            <div class="line">
              <strong>{{ items[kind] }}</strong>
              <span>{{ row.marks[kind]?.confirmed ? '已确认' : '待确认' }}</span>
              <el-button v-if="view.editable" :disabled="busy" text type="primary" @click="edit(kind)">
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
</style>
