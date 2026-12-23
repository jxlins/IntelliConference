<script setup lang="ts">
import { Search } from '@element-plus/icons-vue'
const query = defineModel<string>({required:true})
const state = defineModel<string>('state')
defineProps<{ placeholder:string; count:number; total:number; options?:Record<string,string>; label?:string }>()
const emit = defineEmits<{reset:[]}>()
function reset() {
  query.value = ''
  state.value = ''
  emit('reset')
}
</script>

<template>
  <div class="record-filters" role="search">
    <el-input v-model="query" clearable :prefix-icon="Search" :aria-label="placeholder" :placeholder="placeholder" />
    <el-select v-if="options" v-model="state" clearable :placeholder="label || '全部状态'" :aria-label="label || '筛选状态'">
      <el-option v-for="(text,value) in options" :key="value" :value="value" :label="text" />
    </el-select>
    <slot />
    <el-button @click="reset">重置筛选</el-button>
    <span role="status">显示 {{ count }} / {{ total }} 条</span>
  </div>
</template>

<style scoped>
.record-filters { display:flex; align-items:center; flex-wrap:wrap; gap:10px; margin:14px 0; padding:14px;
  background:white; border:1px solid #dfe6ef; border-radius:12px }
.record-filters > .el-input { flex:1 1 260px; min-width:0 }
.record-filters > :deep(.el-select) { flex:0 1 155px; min-width:0 }
.record-filters > span { color:#52657b; font-size:13px; margin-left:auto }
.record-filters :deep(.el-input__wrapper),.record-filters :deep(.el-select__wrapper),.record-filters .el-button { min-height:40px }
@media(max-width:600px) {
  .record-filters > :deep(.el-select) { flex:1 1 130px }
  .record-filters { padding:10px; gap:8px }
}
</style>
