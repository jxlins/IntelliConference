<script setup lang="ts">
import { useRoute } from 'vue-router'
import { getConferenceId } from './router/navigation'
import ConferenceNavigation from './components/ConferenceNavigation.vue'
const route = useRoute()
</script>

<template>
  <ConferenceNavigation v-if="route.meta.conferenceNav && getConferenceId(route.query)" :key="getConferenceId(route.query)">
    <router-view :key="String(route.query.fromTask || '')" />
  </ConferenceNavigation>
  <router-view v-else :key="getConferenceId(route.query)" />
</template>
