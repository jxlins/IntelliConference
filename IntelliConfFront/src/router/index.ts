import { ElMessage } from 'element-plus'
import http from '../utils/http'
import { resolveConferenceId } from '../core/conference'
import { createRouter, createWebHistory } from 'vue-router'
import AuthView from '../views/AuthView.vue'
import ConferencePortal from '../views/ConferencePortal.vue'
import DashboardView from '../views/DashboardView.vue'
import MailComposeView from '../views/MailComposeView.vue'
import ConferenceInfoView from '../views/ConferenceInfoView.vue'
import ConferenceCommitteeInitView from '../views/ConferenceCommitteeInitView.vue'
import ConferenceMailAccountView from '../views/ConferenceMailAccountView.vue'
import ConferenceSetupWizardView from '../views/ConferenceSetupWizardView.vue'
import ConferenceUserManagementView from '../views/ConferenceUserManagementView.vue'
import InvitationLetterView from '../views/InvitationLetterView.vue'
import CommitteeInviteView from '../views/CommitteeInviteView.vue'
import MailWorkflowView from '../views/MailWorkflowView.vue'
import { getConferenceId, safeRedirectTarget } from './navigation'

const authenticated = { requiresAuth: true }
const conferenceScoped = { requiresAuth: true, requiresConference: true, conferenceNav: true }

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/program', name: 'Program', component: () => import('../core/data/ProgramView.vue'), meta: conferenceScoped },
    { path: '/registration', name: 'Registration', component: () => import('../core/data/RegistrationView.vue'), meta: conferenceScoped },
    { path: '/operations', name: 'Operations', component: () => import('../core/data/OperationsView.vue'), meta: conferenceScoped },
    { path: '/tools', name: 'ToolCenter', component: () => import('../tools/ToolCenterView.vue'), meta: conferenceScoped },
    { path: '/papers', name: 'PaperLedger', component: () => import('../core/data/PaperLedgerView.vue'), meta: conferenceScoped },
    { path: '/author-discovery', name: 'AuthorDiscovery', component: () => import('../views/AuthorDiscoveryView.vue'), meta: conferenceScoped },
    {
      path: '/',
      redirect: '/auth'
    },
    {
      path: '/auth',
      name: 'Auth',
      component: AuthView
    },
    {
      path: '/portal',
      name: 'Portal',
      component: ConferencePortal,
      meta: authenticated
    },
    {
      path: '/dashboard',
      name: 'Dashboard',
      component: DashboardView,
      meta: conferenceScoped
    },
    {
      path: '/mail-compose',
      name: 'MailCompose',
      component: MailComposeView,
      meta: conferenceScoped
    },
    {
      path: '/conference-info',
      name: 'ConferenceInfo',
      component: ConferenceInfoView,
      meta: conferenceScoped
    },
    {
      path: '/conference-setup',
      name: 'ConferenceSetup',
      component: ConferenceSetupWizardView,
      meta: conferenceScoped
    },
    {
      path: '/conference-committee-init',
      name: 'ConferenceCommitteeInit',
      component: ConferenceCommitteeInitView,
      meta: conferenceScoped
    },
    {
      path: '/mail-workflow',
      name: 'MailWorkflow',
      component: MailWorkflowView,
      meta: conferenceScoped
    },
    {
      path: '/committee-invite',
      name: 'CommitteeInvite',
      component: CommitteeInviteView
    },
    {
      path: '/conference-users',
      name: 'ConferenceUsers',
      component: ConferenceUserManagementView,
      meta: conferenceScoped
    },
    {
      path: '/conference-mail-account',
      name: 'ConferenceMailAccount',
      component: ConferenceMailAccountView,
      meta: conferenceScoped
    },
    {
      path: '/electronic-seal',
      name: 'ElectronicSeal',
      component: () => import('../views/ElectronicSealView.vue'),
      meta: { requiresAuth: true, conferenceNav: true }
    },
    {
      path: '/invitation-gateway',
      name: 'InvitationGateway',
      component: () => import('../views/InvitationGatewayView.vue'),
      meta: conferenceScoped,
    },
    {
      path: '/invitation-letter',
      name: 'InvitationLetter',
      component: InvitationLetterView,
      meta: conferenceScoped
    },
    {
      path: '/invitation-letter-download',
      name: 'InvitationLetterDownload',
      component: InvitationLetterView,
    },
    {
      path: '/certificate-download',
      name: 'CertificateDownload',
      component: () => import('../views/CertificateDownloadView.vue'),
    },
    {
      path: '/proceedings',
      name: 'Proceedings',
      component: () => import('../views/ProceedingsView.vue'),
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: () => localStorage.getItem('token') ? { name: 'Portal' } : { name: 'Auth' },
    },
  ]
})

// 简单的路由守卫（检查登录状态）
const toolCodes = new Map([['AuthorDiscovery','DISCOVERY'],['InvitationGateway', 'INVITATION'], ['ElectronicSeal', 'SEAL'], ['MailCompose', 'MAIL']])
router.beforeEach(async (to, _from, next) => {
  const token = localStorage.getItem('token')
  
  if (to.meta.requiresAuth && !token) {
    // 登录后恢复用户原本要进入的页面，会议上下文不会丢失。
    next({ name: 'Auth', query: { redirect: to.fullPath } })
  } else if (to.path === '/auth' && token) {
    next(safeRedirectTarget(to.query.redirect) || { name: 'Portal' })
  } else if (to.meta.requiresConference && !getConferenceId(to.query)) {
    // 会议内页面必须带会议标识，避免进入一个加载不出数据的空页面。
    next({ name: 'Portal' })
  } else {
    const code = toolCodes.get(String(to.name))
    // The standalone seal route renders only a meeting picker until a conference is chosen.
    if (code && !(to.name === 'ElectronicSeal' && !getConferenceId(to.query))) {
      try {
        const id = await resolveConferenceId(getConferenceId(to.query))
        const { data } = await http.get(`/api/conferences/${id}/tools`, { params: { taskId: to.query.fromTask } })
        if (!data.data?.some((tool: { code: string }) => tool.code === code)) throw new Error()
      } catch {
        ElMessage.error('工具不可用，请核对会议权限及任务状态')
        next({ name: 'ToolCenter', query: { confId: getConferenceId(to.query) } })
        return
      }
    }
    next()
  }
})

export default router
