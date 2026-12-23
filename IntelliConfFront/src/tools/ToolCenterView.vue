<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'
import { resolveConference } from '../core/conference'
import BusinessHeader from '../core/data/BusinessHeader.vue'
import ToolHistory from './ToolHistory.vue'
import ToolList from './ToolList.vue'

const route = useRoute()
const shortName = computed(() => getConferenceId(route.query))
const conferenceId = ref<string>()
const owner = ref(false)
const problem = ref('')
const retry = ref(0)
const archived = ref(false)
watch([shortName,retry], async ([key], _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  archived.value = false
  conferenceId.value = undefined
  problem.value = ''
  try {
    const info = await resolveConference(key)
    if (!stale) {
      archived.value = info.archived
      owner.value = !!info.access?.owner
      conferenceId.value = info.id
    }
  } catch {
    if (!stale) problem.value = '无法获取会议信息，请返回工作台检查会议状态。'
  }
}, { immediate: true })
</script>

<template>
  <main class="business-page">
    <BusinessHeader title="工具中心" hint="独立操作不会自动完成任务。需要关联任务时，请从任务详情打开工具。"
      :error="problem" :busy="!conferenceId && !problem" :archived="archived" @refresh="retry++" />
    <template v-if="conferenceId">
      <ToolList v-if="!archived" :conference-id="conferenceId" :short-name="shortName" />
      <ToolHistory v-if="owner" :can-review="!archived" :conference-id="conferenceId" />
    </template>
    <el-skeleton v-else-if="!problem" animated :rows="4" />
  </main>
</template>
