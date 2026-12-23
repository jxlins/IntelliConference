<script setup lang="ts">
import AuthorService from '../components/AuthorService.vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'

import { onMounted, onUnmounted } from 'vue'

let robots: HTMLMetaElement | null = null
onMounted(() => {
  robots = document.createElement('meta')
  robots.name = 'robots'
  robots.content = 'noindex,nofollow'
  document.head.append(robots)
})
onUnmounted(() => robots?.remove())

const key = getConferenceId(useRoute().query)
</script>

<template>
  <AuthorService title="会议论文集" hint="查阅 IEIR 2026 会议论文集。" url="/invitation/proceedings.html"
    :supported="!key || key.toUpperCase() === 'IEIR2026'" tall />
</template>
