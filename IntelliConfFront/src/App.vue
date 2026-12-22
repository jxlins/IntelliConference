<script setup lang="ts">
import { useRoute } from 'vue-router'
import { conferenceLocation, getConferenceId } from './router/navigation'
import ConferenceNavigation from './components/ConferenceNavigation.vue'
const route = useRoute()
</script>

<template>
  <ConferenceNavigation v-if="route.meta.conferenceNav && getConferenceId(route.query)" :key="getConferenceId(route.query)">
    <aside v-if="route.query.fromTask && ['InvitationGateway','MailCompose','ElectronicSeal','AuthorDiscovery'].includes(String(route.name))">
      <router-link :to="conferenceLocation('Dashboard', getConferenceId(route.query), { resumeTask: route.query.fromTask })">
        ← 返回原任务
      </router-link>
      工具操作不会自动完成任务，请核对结果后提交。
    </aside>
    <router-view />
  </ConferenceNavigation>
  <router-view v-else :key="getConferenceId(route.query)" />
</template>

<style scoped>
aside { background: #edf6ff; padding: 12px 5%; color: #36516c; font-size: 14px; }
a { color: #10539a; font-weight: 600; margin-right: 16px; }
</style>
