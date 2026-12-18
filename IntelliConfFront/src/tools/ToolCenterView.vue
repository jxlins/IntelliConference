<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'
import { resolveConference } from '../core/conference'
import ToolHistory from './ToolHistory.vue'
import ToolList from './ToolList.vue'

const route = useRoute()
const shortName = computed(() => getConferenceId(route.query))
const conferenceId = ref<number>()
const owner = ref(false)
const problem = ref('')
watch(shortName, async (key, _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  conferenceId.value = undefined
  problem.value = ''
  try {
    const info = await resolveConference(key)
    if (!stale) {
      owner.value = !!info.access?.owner
      conferenceId.value = info.id
    }
  } catch {
    if (!stale) problem.value = '无法获取会议信息，请返回工作台检查会议状态。'
  }
}, { immediate: true })
</script>

<template>
  <main class="center">
    <header>
      <span>{{ shortName }}</span>
      <h1>工具中心</h1>
      <p>在这里单独使用工具。如需关联任务，请从工作台的任务详情进入。</p>
    </header>
    <el-alert v-if="problem" type="error" :title="problem" :closable="false" />
    <ToolList v-else-if="conferenceId" :conference-id="conferenceId" :short-name="shortName" />
    <el-skeleton v-else animated :rows="5" />
    <ToolHistory v-if="conferenceId && owner" can-review :conference-id="conferenceId" />
  </main>
</template>

<style scoped>
.center { max-width: 920px; margin: 36px auto; padding: 0 20px; }
header { padding: 28px; margin-bottom: 24px; background: #133b54; border-radius: 16px; color: white; }
span { color: #99dfd9; font-size: 14px; font-weight: 600; }
h1 { margin: 8px 0; font-size: 28px; }
p { color: #d5e6ee; margin: 0; line-height: 1.7; }
</style>
