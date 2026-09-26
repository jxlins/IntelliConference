<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'

let robots: HTMLMetaElement | null = null
onMounted(() => {
  robots = document.createElement('meta')
  robots.name = 'robots'
  robots.content = 'noindex,nofollow'
  document.head.append(robots)
})
onUnmounted(() => robots?.remove())
</script>

<template>
  <main class="service-page">
    <iframe src="/invitation/proceedings.html" title="IEIR 2026 Conference Proceedings" />
  </main>
</template>

<style scoped>
.service-page { min-height: 100vh; padding: 20px; background: #f3f6fa; }
iframe { display: block; width: min(100%, 900px); height: 1050px; margin: auto; border: 0; }
@media (max-width: 640px) { .service-page { padding: 0; } iframe { height: 1200px; } }
</style>
