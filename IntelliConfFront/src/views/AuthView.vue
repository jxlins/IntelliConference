<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import ConferenceStage from '../components/ConferenceStage.vue'
import axios from 'axios'
import http from '../utils/http'
import { conferenceLocation, safeRedirectTarget } from '../router/navigation'

interface InviteTokenInfo {
  conferenceId: number
  conferenceName: string
  conferenceShortName?: string
  inviteeEmail: string
  roleName: string
  committeeName: string
  invitationStatus: string
  expired: boolean
}

const router = useRouter()
const route = useRoute()

const activeTab = ref<'login' | 'register'>('login')
const loginLoading = ref(false)
const registerLoading = ref(false)
const inviteTokenInfo = ref<InviteTokenInfo | null>(null)
const loginFormRef = ref<FormInstance>()
const registerFormRef = ref<FormInstance>()
const proceedingsReady = ref(false)
const certificatesReady = ref(false)

const inviteToken = computed(() => String(route.query.token || ''))

const loginForm = reactive({
  username: '',
  password: '',
})

const registerForm = reactive({
  username: '',
  email: '',
  password: '',
  rePassword: '',
})

const registerEmailReadonly = computed(() => !!inviteTokenInfo.value?.inviteeEmail)

const validateRePassword = (_rule: unknown, value: string, callback: (error?: Error) => void) => {
  if (!value) {
    callback(new Error('请再次输入密码'))
    return
  }
  if (value !== registerForm.password) {
    callback(new Error('两次密码不一致'))
    return
  }
  callback()
}

const loginRules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

const registerRules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 4, max: 20, message: '用户名须为 4 至 20 个字符', trigger: 'blur' },
  ],
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '请输入有效邮箱', trigger: 'blur' },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, message: '密码至少 6 个字符', trigger: 'blur' },
  ],
  rePassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: validateRePassword, trigger: 'blur' },
  ],
}

function isSuccess(resp: any) {
  return resp?.success || resp?.code === '0'
}

async function loadInviteTokenInfo() {
  if (!inviteToken.value) {
    return
  }
  try {
    const response = await axios.get(`/api/committee-invitations/token/${inviteToken.value}`)
    if (isSuccess(response.data)) {
      inviteTokenInfo.value = response.data.data
      registerForm.email = response.data.data?.inviteeEmail || ''
      if (route.query.mode === 'register') {
        activeTab.value = 'register'
      }
    }
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || '无法读取邀请信息')
  }
}

async function finishInviteAcceptance() {
  if (!inviteToken.value) {
    router.push('/portal')
    return
  }
  const response = await http.post(`/api/committee-invitations/token/${inviteToken.value}/accept`)
  if (!isSuccess(response.data)) {
    throw new Error(response.data?.message || '接受邀请失败')
  }
  const data = response.data.data as InviteTokenInfo
  ElMessage.success('已接受邀请')
  if (data?.conferenceShortName) {
    router.push(conferenceLocation('Dashboard', data.conferenceShortName))
    return
  }
  router.push('/portal')
}

async function handleLogin() {
  if (loginLoading.value || !loginFormRef.value) return
  await loginFormRef.value.validate(async (valid) => {
    if (!valid) return
    loginLoading.value = true
    try {
      const response = await axios.post('/api/intelli-conf/v1/user/login', loginForm)
      if (!isSuccess(response.data)) {
        ElMessage.error(response.data?.message || '登录失败')
        return
      }
      const token = response.data.data?.token
      if (!token) {
        ElMessage.error('未获取登录凭证，请重试')
        return
      }
      localStorage.setItem('token', token)
      localStorage.setItem('username', loginForm.username)
      if (inviteToken.value) {
        await finishInviteAcceptance()
        return
      }
      ElMessage.success('登录成功')
      await router.replace(safeRedirectTarget(route.query.redirect) || { name: 'Portal' })
    } catch (error: any) {
      ElMessage.error(error.response?.data?.message || error.message || '登录失败')
    } finally {
      loginLoading.value = false
    }
  })
}

async function handleRegister() {
  if (registerLoading.value || !registerFormRef.value) return
  await registerFormRef.value.validate(async (valid) => {
    if (!valid) return
    if (inviteTokenInfo.value?.inviteeEmail && registerForm.email.trim().toLowerCase() !== inviteTokenInfo.value.inviteeEmail.toLowerCase()) {
      ElMessage.error('请使用受邀邮箱注册')
      return
    }
    registerLoading.value = true
    try {
      const response = await axios.post('/api/intelli-conf/v1/user', {
        username: registerForm.username,
        email: registerForm.email,
        password: registerForm.password,
      })
      if (!isSuccess(response.data)) {
        ElMessage.error(response.data?.message || '注册失败')
        return
      }
      if (inviteToken.value) {
        loginForm.username = registerForm.username
        loginForm.password = registerForm.password
        activeTab.value = 'login'
        await handleLogin()
        return
      }
      loginForm.username = registerForm.username
      loginForm.password = ''
      ElMessage.success('注册成功，请登录')
      activeTab.value = 'login'
    } catch (error: any) {
      ElMessage.error(error.response?.data?.message || '注册失败')
    } finally {
      registerLoading.value = false
    }
  })
}

async function loadPublicServices() {
  try {
    const response = await axios.get('/invitation/api/health')
    proceedingsReady.value = response.data?.proceedings_ready === true
    certificatesReady.value = response.data?.certificates_ready === true
  } catch {
    proceedingsReady.value = false
    certificatesReady.value = false
  }
}

onMounted(() => {
  loadInviteTokenInfo()
  loadPublicServices()
})
</script>

<template>
  <div class="auth-page">
    <section class="brand-panel">
      <div class="brand">◈ IntelliConf</div>
      <h1>学术会议工作空间</h1>
      <p>筹备会议、安排议程，与团队一起跟进每一项会务工作。</p>
      <ConferenceStage class="stage" />
      <nav class="public-services" aria-label="作者服务 Author services">
        <RouterLink to="/invitation-letter-download">邀请函 Invitation Letter</RouterLink>
        <RouterLink v-if="certificatesReady" to="/certificate-download">参会证明 Certificate</RouterLink>
        <RouterLink v-if="proceedingsReady" to="/proceedings">论文集 Proceedings</RouterLink>
      </nav>
      <div v-if="inviteTokenInfo" class="invite-card">
        <strong>{{ inviteTokenInfo.conferenceName }}</strong>
        <span>{{ inviteTokenInfo.roleName }} · {{ inviteTokenInfo.committeeName }}</span>
        <span>{{ inviteTokenInfo.inviteeEmail }}</span>
      </div>
    </section>

    <section class="auth-card">
      <h2>{{ inviteToken ? '加入受邀会议' : activeTab === 'login' ? '登录 IntelliConf' : '创建个人账号' }}</h2>
      <el-tabs v-model="activeTab" stretch>
        <el-tab-pane label="登录" name="login">
          <el-form @submit.prevent="handleLogin" label-position="top" ref="loginFormRef" :model="loginForm" :rules="loginRules" size="large" class="auth-form">
            <el-form-item label="用户名" prop="username">
              <el-input v-model="loginForm.username" autocomplete="username" placeholder="请输入用户名" clearable />
            </el-form-item>
            <el-form-item label="密码" prop="password">
              <el-input v-model="loginForm.password" type="password" autocomplete="current-password" placeholder="请输入密码" show-password />
            </el-form-item>
            <el-button type="primary" size="large" :loading="loginLoading" class="submit-btn" native-type="submit">
              登录
            </el-button>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="注册" name="register">
          <el-form @submit.prevent="handleRegister" label-position="top" ref="registerFormRef" :model="registerForm" :rules="registerRules" size="large" class="auth-form">
            <el-form-item label="用户名" prop="username">
              <el-input v-model="registerForm.username" autocomplete="username" placeholder="请输入用户名" clearable />
            </el-form-item>
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="registerForm.email" autocomplete="email" placeholder="请输入邮箱" clearable :readonly="registerEmailReadonly" />
            </el-form-item>
            <el-form-item label="密码" prop="password">
              <el-input v-model="registerForm.password" type="password" autocomplete="new-password" placeholder="至少 6 个字符" show-password />
            </el-form-item>
            <el-form-item label="确认密码" prop="rePassword">
              <el-input v-model="registerForm.rePassword" type="password" autocomplete="new-password" placeholder="请再次输入密码" show-password />
            </el-form-item>
            <el-button type="primary" size="large" :loading="registerLoading" class="submit-btn" native-type="submit">
              注册
            </el-button>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </section>
  </div>
</template>

<style scoped>
:global(body:has(.auth-page)) { margin:0 }
.auth-page {
  --el-color-primary:#087568;
  display:grid; grid-template-columns:minmax(0, 1.35fr) minmax(360px, 1fr);
  align-items:center; min-height:100dvh; background:#f4f6fa; color:#182943;
  font:15px/1.6 system-ui,"Microsoft YaHei",sans-serif;
}
.brand-panel {
  display:flex; flex-direction:column; justify-content:center; align-self:stretch;
  padding:48px 10%; color:white; background:#102e45; overflow:hidden;
}
.brand { font-size:22px; font-weight:700; color:#ffda91 }
h1 { font-size:clamp(30px,3.2vw,50px); margin:36px 0 4px }
p { color:#d5e6ee; margin:0 }
.stage { width:115%; margin:24px -13% 24px -2%; mask-image:linear-gradient(to top,transparent,#000 12%,#000 92%,transparent) }
.public-services { display:flex; flex-wrap:wrap; gap:6px 18px }
.public-services a { display:inline-flex; align-items:center; min-height:44px; color:white; text-underline-offset:5px; font-size:14px }
.invite-card { display:grid; padding:14px; background:#ffffff17; border-radius:10px; overflow-wrap:anywhere }
.auth-card { width:min(400px,85%); margin:36px auto; box-sizing:border-box; padding:30px;
  background:white; border-radius:18px; border:1px solid #dde5ed; box-shadow:0 15px 50px #12324a0c }
h2 { margin:0 0 14px; font-size:24px }
.submit-btn { width:100%; height:46px; margin-top:8px }
@media(max-width:760px){
  .auth-page { display:block; padding-bottom:20px }
  .brand-panel { padding:18px 6%; position:relative; isolation:isolate }
  .stage { position:absolute; width:270px; right:-28px; top:0; opacity:.32; z-index:-1; margin:0 }
  h1 { margin:8px 0; font-size:24px }
  p { display:none }
  .auth-card { width:92%; margin:16px auto 0; padding:20px }
}
</style>
