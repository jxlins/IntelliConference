<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '../workflowHttp'
import { matches } from './listView'
import type { Checks, PlannedPaper } from './programChecks'
import { issues } from './programChecks'
import RecordFilters from './RecordFilters.vue'

const props=defineProps<{checks:Checks; api:string; editable:boolean; paperRead:boolean}>()
const emit=defineEmits<{schedule:[paper:PlannedPaper]; saved:[]}>()
const query=ref('')
const filter=ref('')
const editing=ref<PlannedPaper>()
const email=ref('')
const evidence=ref('')
const error=ref('')
const busy=ref(false)
const options={speaker:'待确认报告人',schedule:'未排期',mismatch:'报告人不一致',registration:'报告人待注册'}
const rows=computed(()=>props.checks.papers.map(p=>({...p,missing:issues(p)})))
const visible=computed(()=>rows.value.filter(p=>(!filter.value || p.missing.includes(filter.value as keyof typeof options))
  && matches(query.value,p.number,p.title,p.email,p.slot,...p.authors)))
function open(paper:PlannedPaper) {
  editing.value=paper
  email.value=paper.email || (paper.authors.length===1 ? paper.authors[0] || '' : '')
  evidence.value=''
  error.value=''
}
async function confirm() {
  if (!editing.value || busy.value) return
  busy.value=true
  error.value=''
  const {number,revision}=editing.value
  try {
    await http.post(props.api+'/presenter',{number,revision,email:email.value.trim(),evidence:evidence.value.trim()})
    ElMessage.success('已确认报告人，请核对场次安排')
    editing.value=undefined
    emit('saved')
  } catch (e:any) { error.value=e.response?.data?.message || e.message }
  finally { busy.value=false }
}
</script>

<template>
  <div class="preparation">
    <section class="room-check">
      <h3>会场与岗位 · {{ checks.slots }} 个有效场次</h3>
      <p v-if="checks.venueRequired">已确认会场 · {{ checks.rooms.join('、') || '暂无，请在会务台账填写地点并确认' }}</p>
      <p v-if="checks.unconfirmed.length" class="warning">尚未确认的会场 · {{ checks.unconfirmed.join('、') }}</p>
      <p v-if="checks.conflicts.length" class="warning">{{ checks.conflicts.join('；') }}</p>
      <p v-if="checks.unstaffed.length" :class="{warning:checks.staffRequired}">
        {{ checks.staffRequired ? '待补齐班次' : '排班提示（可选）' }} · {{ checks.unstaffed.join('、') }}
      </p>
      <p v-else-if="checks.slots">各场次均有全程值守。</p>
      <p>会场岗或主管的班次可连续接班，地点须与会场名称完全一致。会场容量、设备和动线请另行核实。</p>
      <slot />
    </section>
    <template v-if="checks.submissions && paperRead">
      <h3>录用稿 {{ rows.length }} 篇 · 未排期 {{ rows.filter(p=>!p.slot).length }} 篇</h3>
      <p v-if="!checks.signed" class="warning">请先在论文与作者签收最新名单。</p>
      <RecordFilters v-model="query" v-model:state="filter" :options="options" label="全部核对项"
        placeholder="稿号、标题、报告人或场次" :count="visible.length" :total="rows.length" />
      <article v-for="p in visible" :key="p.number">
        <div><strong>{{ p.number }} · {{ p.title }}</strong>
          <p>{{ p.email || '未确认报告人' }} · {{ p.slot || '未排期' }}</p>
          <p v-if="p.evidence">确认依据 · {{ p.evidence }}</p>
          <span v-if="p.exception">注册例外已批准</span>
          <span v-for="key in p.missing" :key="key" class="warning">{{ options[key] }}</span>
        </div>
        <div v-if="editable" class="actions">
          <el-button :disabled="!checks.signed" @click="open(p)">{{ p.email?'变更报告人':'确认报告人' }}</el-button>
          <el-button type="primary" :disabled="!p.email || !checks.signed" @click="emit('schedule',p)">{{ p.slot?'调整场次':'安排场次' }}</el-button>
        </div>
      </article>
      <el-empty v-if="!visible.length" description="没有匹配的录用稿" />
    </template>
    <el-drawer :model-value="!!editing" title="确认论文报告人" size="min(480px,100vw)" @close="editing=undefined">
      <el-form v-if="editing" label-position="top" class="speaker-form">
        <strong>{{ editing.number }} · {{ editing.title }}</strong>
        <p>可选署名作者，也可输入另行确认的报告人邮箱。变更后请同步调整已排场次。</p>
        <el-form-item label="报告人邮箱">
          <el-select v-model="email" filterable allow-create default-first-option placeholder="选择作者或输入邮箱后回车">
            <el-option v-for="author in editing.authors" :key="author" :value="author" :label="author" />
          </el-select>
        </el-form-item>
        <el-form-item label="确认依据或变更原因"><el-input v-model="evidence" maxlength="300" placeholder="确认回执编号" /></el-form-item>
        <p v-if="error" role="alert">{{ error }}</p>
        <el-button type="primary" :loading="busy" :disabled="!email.trim() || !evidence.trim()" @click="confirm">保存报告人</el-button>
      </el-form>
    </el-drawer>
  </div>
</template>

<style scoped>
.preparation,.speaker-form { color:#254459; overflow-wrap:anywhere; font-size:14px; line-height:1.6 }
.room-check,article { border:1px solid #dce6ee; border-radius:12px; padding:16px; margin-bottom:12px; background:white }
.room-check { background:#f3faf8 }
article,.actions { display:flex; align-items:center; gap:8px; flex-wrap:wrap }
article { justify-content:space-between }
article>div { min-width:0 }
.actions .el-button { margin:0; min-height:40px }
h3 { font-size:16px; margin:4px 0 }
p { color:#506779; margin:6px 0 }
span { margin-right:14px }
.warning,[role=alert] { color:#994019 }
</style>
