<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { exceptionKinds, type ExceptionKind, type ExceptionEntry } from './paperProgress'
import http from '../workflowHttp'

const props = defineProps<{api:string; version:number; numbers:string[]; kind:ExceptionKind; entry?:ExceptionEntry}>()
const emit = defineEmits<{saved:[]}>()
const selected = ref(props.numbers.length===1 ? props.numbers[0] : '')
const basis = ref('')
const busy = ref(false)
const error = ref('')
async function submit(action:'REQUEST'|'APPROVE'|'REJECT'|'REVOKE') {
  if (busy.value || !selected.value || !basis.value.trim()) return
  busy.value = true
  error.value = ''
  try {
    await http.post(props.api+'/exceptions',{action,kind:props.kind,version:props.version,number:selected.value,
      basis:basis.value.trim(),requestId:props.entry?.id})
    ElMessage.success(action==='REQUEST'?'已提交例外申请，请由其他组织者或大会主席审批':'已记录审批结果')
    emit('saved')
  } catch (e:any) {
    error.value = e.response?.data?.message || e.message || '保存失败，请刷新核对'
  } finally { busy.value=false }
}
</script>

<template>
  <details class="exception-form">
    <summary>{{ entry ? entry.decision==='APPROVED'?'撤销批准':'审批例外' : '申请例外' }} · {{ exceptionKinds[kind] }}</summary>
    <el-select v-if="numbers.length>1" v-model="selected" filterable placeholder="选择稿号" :disabled="busy">
      <el-option v-for="number in numbers" :key="number" :value="number" :label="number" />
    </el-select>
    <p v-else>稿号 {{ selected }} · 名单第 {{ version }} 版</p>
    <el-input v-model="basis" type="textarea" maxlength="500" :rows="2" :disabled="busy"
      :placeholder="entry?'填写审批意见或撤销原因':'填写原因与依据编号，请勿填写个人或财务信息'" />
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="actions">
      <el-button v-if="!entry" :disabled="busy || !selected || !basis.trim()" type="primary" @click="submit('REQUEST')">提交例外申请</el-button>
      <el-button v-else-if="entry.decision==='APPROVED'" :disabled="busy || !basis.trim()" type="danger" @click="submit('REVOKE')">确认撤销批准</el-button>
      <template v-else>
        <el-button :disabled="busy || !basis.trim()" @click="submit('REJECT')">驳回例外</el-button>
        <el-button :disabled="busy || !basis.trim()" type="primary" @click="submit('APPROVE')">批准例外</el-button>
      </template>
    </div>
  </details>
</template>

<style scoped>
.exception-form { margin:10px 0; font-size:14px; overflow-wrap:anywhere }
summary { color:#087568; font-weight:600; cursor:pointer; padding:8px 0 }
.actions { display:flex; gap:8px; flex-wrap:wrap; margin-top:10px }
.actions button { margin:0 }
.el-select { margin-bottom:10px }
[role=alert] { color:#a33619 }
</style>
