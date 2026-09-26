<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'

const route = useRoute()
const loaded = ref(false)
const conferenceId = computed(() => getConferenceId(route.query))
const supported = computed(() => !conferenceId.value || conferenceId.value.toUpperCase() === 'IEIR2026')
const invitationUrl = computed(() => '/invitation/author.html?conference_id=1&embedded=1')
</script>

<template>
  <main class="invitation-page">
    <header class="page-header">
      <div>
        <p class="eyebrow">IEIR 2026 · Author Services</p>
        <h1>作者邀请函</h1>
        <p>录用作者可使用姓名和论文 ID 核验身份，在线生成、预览并下载邀请函 PDF。</p>
      </div>
      <a
        v-if="supported"
        class="open-link"
        :href="invitationUrl"
        target="_blank"
        rel="noopener"
      >独立打开</a>
    </header>

    <el-alert
      v-if="!supported"
      title="当前邀请函服务仅面向 IEIR2026"
      type="info"
      :closable="false"
      show-icon
    />

    <section v-else class="invitation-shell">
      <div v-if="!loaded" class="loading">邀请函服务加载中…</div>
      <iframe
        :src="invitationUrl"
        title="IEIR 2026 作者邀请函"
        @load="loaded = true"
      />
    </section>
  </main>
</template>

<style scoped>
.invitation-page {
  min-height: calc(100vh - 56px);
  padding: 28px;
  background: #f4f7fb;
  color: #172033;
}
.page-header {
  max-width: 1120px;
  margin: 0 auto 18px;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24px;
}
.eyebrow {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: .04em;
  text-transform: uppercase;
}
h1 { margin: 0; font-size: 28px; }
.page-header p:last-child { margin: 8px 0 0; color: #64748b; }
.open-link {
  padding: 9px 15px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #fff;
  color: #1d4ed8;
  text-decoration: none;
  white-space: nowrap;
}
.invitation-shell {
  position: relative;
  max-width: 1120px;
  min-height: 760px;
  margin: 0 auto;
  overflow: hidden;
  border: 1px solid #dce4ec;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 12px 36px rgba(15, 23, 42, .08);
}
.invitation-shell iframe {
  display: block;
  width: 100%;
  min-height: 820px;
  border: 0;
}
.loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: #64748b;
  background: #fff;
}
@media (max-width: 720px) {
  .invitation-page { padding: 18px 12px; }
  .page-header { flex-direction: column; }
  .invitation-shell iframe { min-height: 900px; }
}
</style>
