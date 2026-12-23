<script setup lang="ts">
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { conferenceLocation, getConferenceId } from '../router/navigation'

defineProps<{ title:string; url:string; hint:string; supported?:boolean; tall?:boolean }>()
const route = useRoute()
const key = getConferenceId(route.query)
const loaded = ref(false)
</script>

<template>
  <main class="author-service">
    <header>
      <div>
        <small>IEIR 2026 · Author Services</small>
        <h1>{{ title }}</h1>
        <p>{{ hint }}</p>
      </div>
      <nav>
        <router-link v-if="key && route.meta.conferenceNav" :to="conferenceLocation('Dashboard',key)">返回工作台</router-link>
        <a v-if="supported" :href="url" target="_blank" rel="noopener">独立打开 ↗</a>
      </nav>
    </header>
    <el-alert v-if="!supported" type="info" :closable="false" title="此服务仅适用于 IEIR 2026，请核对会议。" />
    <section v-else>
      <p v-if="!loaded" role="status">服务加载中… 如长时间未显示，可独立打开。</p>
      <iframe :src="url" :title="'IEIR 2026 ' + title" :class="{tall}" @load="loaded=true" />
    </section>
  </main>
</template>

<style scoped>
.author-service { max-width:1040px; margin:auto; padding:24px; font:15px/1.6 system-ui,sans-serif; color:#132b49 }
header,nav { display:flex; align-items:center; flex-wrap:wrap; gap:12px }
header { justify-content:space-between; margin-bottom:18px }
h1,p { margin:4px 0 }
h1 { font-size:26px }
small,a { color:#087568; font-weight:600 }
a { display:inline-flex; align-items:center; min-height:44px }
section { background:white; border:1px solid #dce5ed; border-radius:14px; overflow:hidden }
iframe { width:100%; height:850px; display:block; border:0 }
iframe.tall { height:1100px }
@media(max-width:640px) { .author-service { padding:12px } iframe { height:930px } iframe.tall { height:1200px } }
</style>
