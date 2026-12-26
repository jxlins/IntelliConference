<script setup lang="ts">
import { useRoute } from 'vue-router'
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { conferenceLocation, getConferenceId } from '../../router/navigation'

defineProps<{ title:string; hint:string; busy?:boolean; error?:string; archived?:boolean; hideRefresh?:boolean }>()
defineEmits<{refresh:[]}>()
const route = useRoute()
</script>

<template>
  <div class="business-head">
    <div>
      <h1>{{ title }} <el-tag v-if="archived" type="info">已归档 · 只读</el-tag></h1>
      <p>{{ hint }}</p>
    </div>
    <div class="head-actions">
      <router-link :to="conferenceLocation('Dashboard',getConferenceId(route.query),{resumeTask:route.query.fromTask})">
        <el-icon><ArrowLeft /></el-icon>{{ route.query.fromTask ? '返回原任务' : '返回工作台' }}
      </router-link>
      <el-button v-if="!hideRefresh" :icon="Refresh" :loading="busy" @click="$emit('refresh')">{{ error ? '重新加载' : '刷新' }}</el-button>
      <slot />
    </div>
  </div>
  <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
</template>

<style>
/* Keep table widths stable when filtering adds or removes the page scrollbar. */
html:has(.business-page) { scrollbar-gutter:stable }
.workspace .business-page {
  --el-color-primary:#087568; --el-color-primary-light-9:#edf8f6;
  max-width:1280px; margin:0 auto; padding:24px; box-sizing:border-box;
  background:#f4f6fa; color:#182943; font:15px/1.55 system-ui,"Microsoft YaHei",sans-serif;
}
.business-page .business-head,.business-page .head-actions {
  display:flex; align-items:center; gap:10px; flex-wrap:wrap;
}
.business-page .business-head { justify-content:space-between; margin-bottom:20px }
.business-page .business-head h1 { font-size:25px; margin:0; line-height:1.4 }
.business-page .business-head p { margin:5px 0 0; color:#52657b; font-size:14px }
.business-page .head-actions a { display:inline-flex; align-items:center; gap:5px; color:#08685e; text-decoration:none; min-height:44px }
.business-page .head-actions .el-button { margin:0; min-height:44px }
.business-page .el-table { border-radius:12px; --el-table-header-bg-color:#e5eef3; --el-table-header-text-color:#24425a }
.business-page .el-table .cell { overflow-wrap:anywhere }
.business-page .el-tabs__item { height:48px }
.business-page .el-tabs__content { min-width:0 }
.business-page .compact-row { display:grid; gap:4px; font-size:13px; color:#52657b; line-height:1.5; word-break:break-word }
.business-page .compact-row strong { font-size:15px; color:#18364e }
@media(max-width:760px) {
  .workspace .business-page { padding:16px 12px }
  .business-page .head-actions { gap:6px; font-size:14px }
  .business-page .el-button { min-height:40px; margin-left:0; padding:8px; white-space:normal }
  .business-page .el-dialog { max-width:96vw }
  .business-page .el-table .cell { padding:0 7px }
  .business-page .el-pagination { flex-wrap:wrap; justify-content:center }
}
</style>
