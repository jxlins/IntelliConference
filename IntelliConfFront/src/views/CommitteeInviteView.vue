<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import axios from 'axios'
import http from '../utils/http'
import { conferenceLocation } from '../router/navigation'

interface InviteTokenInfo {
  conferenceId: number
  conferenceName: string
  conferenceShortName?: string
  inviteeEmail: string
  inviteeName?: string
  roleName: string
  committeeName: string
  invitationStatus: string
  expired: boolean
  expiredAt?: string
}

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const accepting = ref(false)
const declining = ref(false)
const invite = ref<InviteTokenInfo | null>(null)

const problem = ref('')
const states:Record<string,string> = {ACCEPTED:'已接受邀请', DECLINED:'已拒绝邀请', CANCELLED:'邀请已撤销', EXPIRED:'邀请已过期，请联系会议秘书重新发送'}
const available = computed(() => invite.value?.invitationStatus === 'SENT' && !invite.value.expired)
let version = 0
function isSuccess(resp: any) {
  return resp?.success || resp?.code === '0'
}

async function loadInvite() {
  const request = ++version
  invite.value = null
  problem.value = ''
  loading.value = false
  const token = String(route.query.token || '')
  if (!token) {
    problem.value = '邀请链接缺少凭证，请打开邀请邮件中的完整链接'
    return
  }
  loading.value = true
  try {
    const response = await axios.get(`/api/committee-invitations/token/${token}`)
    if (request !== version) return
    if (isSuccess(response.data) && response.data.data) {
      invite.value = response.data.data
    } else {
      problem.value = response.data?.message || '加载邀请信息失败'
    }
  } catch (error: any) {
    if (request === version) problem.value = error.response?.data?.message || '加载邀请信息失败'
  } finally {
    if (request === version) loading.value = false
  }
}

async function acceptInvite() {
  const token = String(route.query.token || '')
  if (!token || accepting.value || declining.value || !available.value) return
  if (!localStorage.getItem('token')) {
    router.push(`/auth?token=${encodeURIComponent(token)}&mode=accept`)
    return
  }
  accepting.value = true
  try {
    const response = await http.post(`/api/committee-invitations/token/${token}/accept`)
    if (!isSuccess(response.data)) {
      if (String(response.data?.message || '').includes('Token')) {
        localStorage.removeItem('token')
        localStorage.removeItem('username')
        router.push(`/auth?token=${encodeURIComponent(token)}&mode=accept`)
        return
      }
      ElMessage.error(response.data?.message || '接受邀请失败')
      return
    }
    ElMessage.success('已接受邀请，您已正式加入会议委员会')
    const data = response.data.data as InviteTokenInfo
    if (data?.conferenceShortName) {
      router.push(conferenceLocation('Dashboard', data.conferenceShortName))
      return
    }
    router.push('/portal')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '接受邀请失败，请确认当前账号邮箱与受邀邮箱一致')
  } finally {
    accepting.value = false
  }
}

async function declineInvite() {
  const token = String(route.query.token || '')
  if (!token || accepting.value || declining.value || !available.value) return
  if (!await ElMessageBox.confirm('确定拒绝「' + invite.value?.conferenceName + '」的邀请吗？','拒绝邀请',
    { confirmButtonText:'确认拒绝', cancelButtonText:'返回' }).catch(() => false)) return
  if (token !== route.query.token) return
  declining.value = true
  try {
    const response = await axios.post(`/api/committee-invitations/token/${token}/decline`, {})
    if (isSuccess(response.data)) {
      ElMessage.success('已拒绝本次邀请')
      await loadInvite()
      return
    }
    ElMessage.error(response.data?.message || '拒绝邀请失败')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '拒绝邀请失败')
  } finally {
    declining.value = false
  }
}

watch(() => route.query.token,loadInvite,{immediate:true})
</script>

<template>
  <div class="invite-page" v-loading="loading">
    <section class="invite-card">
      <p class="eyebrow">IntelliConf · 委员会邀请</p>
      <h1>{{ invite?.conferenceName || '会议委员会邀请' }}</h1>
      <div v-if="invite" class="invite-meta">
        <span>{{ invite.roleName }}</span>
        <span>{{ invite.committeeName }}</span>
        <span>{{ invite.inviteeEmail }}</span>
      </div>
      <el-alert v-if="problem" type="error" :closable="false" :title="problem">
        <el-button v-if="route.query.token" @click="loadInvite">重新加载</el-button>
      </el-alert>
      <div v-if="invite && !available" class="invite-notice">{{ states[invite.invitationStatus] || (invite.expired ? states.EXPIRED : '当前邀请不可操作') }}</div>
      <template v-if="invite && available">
      <div class="invite-notice">
        您受邀担任<strong>{{ invite.roleName }}</strong>。接受后系统才会将您加入委员会，并向您展示该角色需要处理的会议任务。
      </div>
      <p class="invite-desc">请使用受邀邮箱 <strong>{{ invite?.inviteeEmail }}</strong> 登录或注册后确认。</p>
      <div class="actions">
        <el-button type="primary" :loading="accepting" :disabled="accepting || declining" @click="acceptInvite">同意并加入委员会</el-button>
        <el-button :loading="declining" :disabled="accepting || declining" @click="declineInvite">拒绝邀请</el-button>
      </div>
      </template>
    </section>
  </div>
</template>

<style scoped>
.invite-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: #f4f7fb;
}

.invite-card {
  width: min(560px, 100%);
  padding: 32px;
  border: 1px solid #e5e7eb;
  border-radius: 18px;
  background: #fff;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.08);
}

.eyebrow {
  margin: 0 0 12px;
  color: #2563eb;
  font-size: 13px;
  font-weight: 800;
  letter-spacing: 0.12em;
  text-transform: uppercase;
}

.invite-card h1 {
  margin: 0;
  color: #0f172a;
  font-size: 28px;
}

.invite-meta {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 16px;
  color: #475569;
}

.invite-desc {
  margin: 18px 0 0;
  color: #64748b;
  line-height: 1.7;
}

.invite-notice {
  margin-top: 22px;
  padding: 16px;
  border: 1px solid #dbe6fb;
  border-radius: 12px;
  color: #45536d;
  background: #f3f7ff;
  line-height: 1.7;
}

.actions {
  display: flex;
  gap: 12px;
  margin-top: 24px;
}
.invite-page { --el-color-primary:#087568; box-sizing:border-box }
.invite-card { box-sizing:border-box; min-width:0; overflow-wrap:anywhere; border-top:5px solid #087568 }
.eyebrow { color:#087568 }
.actions { flex-wrap:wrap }
.actions :deep(.el-button) { min-height:44px; margin:0 }
@media(max-width:600px){.invite-page,.invite-card{padding:16px}}
</style>
