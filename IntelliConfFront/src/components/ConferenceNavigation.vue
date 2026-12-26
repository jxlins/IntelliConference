<script setup lang="ts">
import { computed, onMounted, provide, ref, watch, type Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Menu, Calendar, Message, Setting, Stamp, Tickets, UserFilled } from '@element-plus/icons-vue'
import { conferenceLocation, getConferenceId, type ConferenceRouteName } from '../router/navigation'

import { refreshConferenceAccess, resolveConference, type DataAccess } from '../core/conference'

import ConferenceSwitcher from './ConferenceSwitcher.vue'

interface NavigationLeaf {
  name: ConferenceRouteName
  label: string
}

interface NavigationGroup {
  label: string
  icon: Component
  items: NavigationLeaf[]
}

const route = useRoute()
const router = useRouter()
function logout() {
  localStorage.removeItem('token')
  localStorage.removeItem('username')
  router.push({ name: 'Auth' })
}
const confId = computed(() => getConferenceId(route.query))
const expanded = ref(false)
const title = ref('')
const failed = ref(false)
const retry = ref(0)
provide(refreshConferenceAccess, () => {
  staffManager.value = false
  retry.value++
})
watch(() => route.fullPath, () => { expanded.value = false })
const readiness = ref({ proceedings: false, certificates: false })

const navigationGroups: NavigationGroup[] = [
  {
    label: '工作台',
    icon: Calendar,
    items: [{ name: 'Dashboard', label: '会议工作台' }],
  },
  {
    label: '会议设置',
    icon: Setting,
    items: [
      { name: 'ConferenceInfo', label: '会议信息' },
      { name: 'ConferenceSetup', label: '流程与时间轴' },
      { name: 'ConferenceCommitteeInit', label: '委员会邀请' },
    ],
  },
  {
    label: '会议数据',
    icon: UserFilled,
    items: [
      { name: 'ConferenceUsers', label: '参会者与委员会' },
      { name: 'Operations', label: '会务台账' },
      { name: 'Program', label: '议程与现场' },
      { name: 'Registration', label: '注册与签到' },
      { name: 'PaperLedger', label: '论文与作者' },
      { name: 'AuthorDiscovery', label: '潜在投稿者发现' },
    ],
  },
  {
    label: '邮件中心',
    icon: Message,
    items: [
      { name: 'MailWorkflow', label: '自动化与审核' },
      { name: 'ConferenceMailAccount', label: '会议邮箱' },
    ],
  },
  {
    label: '工具中心',
    icon: Stamp,
    items: [{ name: 'ToolCenter', label: '工具中心' }],
  },
  {
    label: '作者服务',
    icon: Tickets,
    items: [
      { name: 'InvitationLetter', label: '作者邀请函' },
      { name: 'CertificateDownload', label: '参会证明' },
      { name: 'Proceedings', label: '会议论文集' },
    ],
  },
]

const staffManager = ref(false)
const access = ref<DataAccess>()
watch([confId, retry], async ([key], _, onCleanup) => {
  staffManager.value = false
  access.value = undefined
  failed.value = false
  title.value = ''
  if (!key) return
  let current = true
  onCleanup(() => { current = false })
  try {
    const context = await resolveConference(key)
    if (current) {
      title.value = context.title
      staffManager.value = context.staffManager && !context.archived
      access.value = context.access
    }
  } catch { if (current) failed.value = true }
}, { immediate: true })

const visibleGroups = computed(() => navigationGroups.map(group => ({
  ...group,
  items: group.items.filter(item =>
    (Boolean(title.value) || item.name === 'Dashboard')
    && (!['ConferenceCommitteeInit', 'ConferenceSetup'].includes(item.name) || staffManager.value)
    && (item.name !== 'Program' || access.value?.programRead)
    && (item.name !== 'Operations' || access.value?.operations?.length)
    && (item.name !== 'PaperLedger' || access.value?.paperRead)
    && (!['Proceedings','CertificateDownload','InvitationLetter'].includes(item.name) || confId.value.toUpperCase() === 'IEIR2026')
    && (item.name !== 'Proceedings' || readiness.value.proceedings)
    && (item.name !== 'CertificateDownload' || readiness.value.certificates)),
})).filter(group => group.items.length))

onMounted(async () => {
  try {
    const response = await fetch('/invitation/api/health')
    if (!response.ok) return
    const status = await response.json()
    readiness.value = {
      proceedings: status.proceedings_ready === true,
      certificates: status.certificates_ready === true,
    }
  } catch { /* Keep unavailable services hidden. */ }
})

const tools = ['InvitationGateway', 'ElectronicSeal', 'MailCompose']
function active(name: ConferenceRouteName) {
  return route.name === name || (name === 'ToolCenter' && tools.includes(String(route.name)))
}
</script>

<template>
  <div class="workspace">
    <header class="bar">
      <button class="toggle" aria-controls="meeting-nav" :aria-expanded="expanded"
        aria-label="会议菜单" @click="expanded = !expanded"><el-icon><Menu /></el-icon></button>
      <router-link class="brand" :to="{ name: 'Portal' }"><span>◈</span> IntelliConf</router-link>
      <div class="identity">
        <small>{{ confId }}</small>
        <strong :title="title">{{ title || (failed ? '会议信息不可用' : '正在加载会议…') }}</strong>
      </div>
      <ConferenceSwitcher :current="confId" />
    </header>
    <nav id="meeting-nav" :class="{ expanded }" aria-label="会议功能导航" @keydown.esc="expanded = false">
      <router-link :to="{ name: 'Portal' }"><el-icon><ArrowLeft /></el-icon>我的会议</router-link>
      <div v-for="group in visibleGroups" :key="group.label" class="group">
        <div v-if="group.items.length > 1" class="label">
          <el-icon><component :is="group.icon" /></el-icon>{{ group.label }}
        </div>
        <router-link v-for="item in group.items" :key="item.name"
          :to="conferenceLocation(item.name, confId)" :class="{ active: active(item.name) }"
          @click="expanded = false">
          <el-icon v-if="group.items.length === 1"><component :is="group.icon" /></el-icon>
          {{ item.label }}
        </router-link>
      </div>
      <button class="logout" @click="logout">退出登录</button>
    </nav>
    <div class="content">
      <div v-if="failed" role="alert" class="warning">无法加载会议导航，请检查权限或网络。
        <el-button @click="retry++">重试</el-button>
      </div>
      <slot />
    </div>
  </div>
</template>

<style scoped>
:global(body:has(.workspace)) { margin:0 }
.workspace {
  --bar-height:68px;
  display:grid;
  grid-template-columns:196px minmax(0,1fr);
  grid-template-rows:var(--bar-height) 1fr;
  min-height:100dvh;
  background:#f4f6fa;
  color:#182943;
  font:15px/1.5 system-ui,"Microsoft YaHei",sans-serif;
}
.bar, .brand, nav a, .label { display:flex; align-items:center; gap:10px }
.bar {
  grid-column:1/-1; position:sticky; top:0; z-index:110;
  background:white; border-bottom:1px solid #dfe6ef; padding:0 20px;
}
.bar a, nav a { text-decoration:none }
.brand { width:166px; font-size:21px; font-weight:700; color:#132b49 }
.brand span { color:#087568; font-size:26px }
.identity { flex:1; min-width:0 }
.identity > * { display:block; overflow:hidden; text-overflow:ellipsis; white-space:nowrap }
.identity small { color:#526780 }
nav {
  align-self:start; position:sticky; top:var(--bar-height); height:calc(100dvh - var(--bar-height));
  box-sizing:border-box; overflow:auto; background:#132b49; padding:12px;
}
.group { margin-top:8px; border-top:1px solid #ffffff24; padding-top:8px }
.label { font-size:13px; color:#b7ccde; padding:6px 10px }
nav a { min-height:44px; padding:0 10px; color:#eff6fc; border-radius:8px }
nav a:hover { background:#254464 }
.logout { background:transparent; color:white; font:inherit; cursor:pointer; border:0;
  min-height:44px; padding:0 10px; margin-top:12px }
nav a.active { background:#087568; color:white; font-weight:600; box-shadow:inset 3px 0 #ffda91 }
nav a:focus-visible,.bar :focus-visible { outline:3px solid #ec9826 }
.content { min-width:0; overflow-x:auto }
.warning { padding:12px; background:#fff4da; color:#783c18 }
.toggle { display:none }
@media(max-width:1100px) {
  .workspace { display:block; --bar-height:62px }
  .bar { padding:0 10px; height:var(--bar-height); box-sizing:border-box }
  .toggle { display:grid; place-items:center; background:#132b49; color:white;
    border:0; border-radius:8px; width:44px; height:44px; font-size:20px }
  nav { display:none; position:fixed; left:0; width:min(300px,95vw); z-index:109;
    box-shadow:6px 12px 20px #102e4540 }
  nav.expanded { display:block }
}
@media(max-width:640px) { .brand { display:none } }
</style>
