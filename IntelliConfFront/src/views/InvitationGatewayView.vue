<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BusinessHeader from '../core/data/BusinessHeader.vue'
import { CopyDocument, Link, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '../utils/http'
import { executionHeaders } from '../tools/execution'
import { getConferenceId } from '../router/navigation'

interface ConferenceInfo { organizer: boolean; id: number; title: string; shortName: string }
interface InvitationConfig {
  conferenceId: number
  generatorConferenceId: number
  enabled: boolean
  publicApiKey: string
  adminUrl: string
  publicApiBaseUrl: string
  eligibilityPath: string
  pdfPath: string
}

const route = useRoute()
const router = useRouter()
const confKey = computed(() => getConferenceId(route.query))
const conference = ref<ConferenceInfo | null>(null)
const loading = ref(false)
const problem = ref('')
const saving = ref(false)
const testing = ref(false)
const downloading = ref(false)
const config = reactive<InvitationConfig>({
  conferenceId: 0, generatorConferenceId: 0, enabled: false, publicApiKey: '',
  adminUrl: '', eligibilityPath: '', pdfPath: '',
  publicApiBaseUrl: '',
})
const testForm = reactive({ authorName: '', paperId: '' })
const testResult = ref<{ eligible: boolean; paperTitle?: string } | null>(null)

const apiOrigin = computed(() => (config.publicApiBaseUrl || window.location.origin).replace(/\/$/, ''))
const eligibilityUrl = computed(() => config.eligibilityPath ? apiOrigin.value + config.eligibilityPath : '')
const pdfUrl = computed(() => config.pdfPath ? apiOrigin.value + config.pdfPath : '')
const websiteSnippet = computed(() => [
  `const response = await fetch('${pdfUrl.value}', {`,
  `  method: 'POST',`,
  `  headers: {`,
  `    'Content-Type': 'application/json',`,
  `    'X-Invitation-Key': '${config.publicApiKey || '请先保存配置'}'`,
  `  },`,
  `  body: JSON.stringify({ authorName, paperId })`,
  `});`,
  `if (!response.ok) throw new Error((await response.json()).message);`,
  `const blob = await response.blob();`,
  `const url = URL.createObjectURL(blob);`,
  `const link = Object.assign(document.createElement('a'), { href: url, download: 'invitation.pdf' });`,
  `link.click();`,
  `URL.revokeObjectURL(url);`,
].join('\n'))

function isSuccess(response: any) { return response?.code === '0' || response?.success }
function applyConfig(value: InvitationConfig) { Object.assign(config, value || {}) }

async function load() {
  if (!confKey.value) return router.replace({ name: 'Portal' })
  problem.value = ''
  loading.value = true
  try {
    const conferenceResponse = await http.get(`/api/intelli-conf/v1/conference/${confKey.value}`)
    if (!isSuccess(conferenceResponse.data)) throw new Error(conferenceResponse.data?.message || '读取会议信息失败')
    conference.value = conferenceResponse.data.data
    if (!conference.value?.organizer) return
    const response = await http.get(`/api/conferences/${conference.value!.id}/invitation-config`)
    if (!isSuccess(response.data)) throw new Error(response.data?.message || '读取邀请函配置失败')
    applyConfig(response.data.data)
    if (!config.generatorConferenceId) config.generatorConferenceId = conference.value!.id
  } catch (error: any) {
    problem.value = error.response?.data?.message || error.message || '读取邀请函配置失败'
  } finally { loading.value = false }
}

async function save() {
  if (!conference.value?.id || !config.generatorConferenceId) return ElMessage.warning('请填写邀请函服务会议ID')
  saving.value = true
  try {
    const response = await http.put(`/api/conferences/${conference.value.id}/invitation-config`, {
      generatorConferenceId: config.generatorConferenceId,
      enabled: config.enabled,
    }, { headers: executionHeaders(route.query) })
    if (!isSuccess(response.data)) throw new Error(response.data?.message || '保存失败')
    applyConfig(response.data.data)
    ElMessage.success('邀请函官网接口配置已保存')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '保存失败')
  } finally { saving.value = false }
}

async function rotateKey() {
  if (!conference.value?.id) return
  await ElMessageBox.confirm('更换密钥后，会议官网中的旧密钥会立即失效。', '更换接口密钥', { type: 'warning' })
  const response = await http.post(`/api/conferences/${conference.value.id}/invitation-config/rotate-key`)
  if (!isSuccess(response.data)) return ElMessage.error(response.data?.message || '更换失败')
  applyConfig(response.data.data)
  ElMessage.success('接口密钥已更换')
}

async function testEligibility() {
  if (!conference.value?.id || !testForm.authorName.trim() || !testForm.paperId.trim()) {
    return ElMessage.warning('请输入作者名和文章ID')
  }
  testing.value = true
  testResult.value = null
  try {
    const response = await http.post(`/api/conferences/${conference.value.id}/invitation-config/test`, testForm, { headers: executionHeaders(route.query) })
    if (!isSuccess(response.data)) throw new Error(response.data?.message || '测试失败')
    testResult.value = response.data.data
    if (response.data.data?.eligible) ElMessage.success('已找到录用论文')
    else ElMessage.warning('未找到匹配的已录用论文')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '测试失败')
  } finally { testing.value = false }
}

async function testDownload() {
  if (!config.enabled) return ElMessage.warning('请先启用并保存官网获取功能')
  if (!testForm.authorName.trim() || !testForm.paperId.trim()) return ElMessage.warning('请输入作者名和文章ID')
  downloading.value = true
  try {
    const response = await http.post(config.pdfPath, testForm, {
      responseType: 'blob', timeout: 130000,
      headers: { 'X-Invitation-Key': config.publicApiKey },
    })
    if (!String(response.headers['content-type'] || '').includes('application/pdf')) {
      const payload = JSON.parse(await response.data.text())
      throw new Error(payload.message || '未返回PDF')
    }
    const url = URL.createObjectURL(response.data)
    const link = Object.assign(document.createElement('a'), { href: url, download: `invitation-${testForm.paperId}.pdf` })
    link.click()
    URL.revokeObjectURL(url)
  } catch (error: any) {
    let message = error.message || '下载失败'
    if (error.response?.data instanceof Blob) {
      try { message = JSON.parse(await error.response.data.text()).message || message } catch { /* ignore */ }
    }
    ElMessage.error(message)
  } finally { downloading.value = false }
}

async function copy(text: string) {
  await navigator.clipboard.writeText(text)
  ElMessage.success('已复制')
}

function openAdmin() {
  if (config.adminUrl) window.open(config.adminUrl, '_blank', 'noopener')
}

onMounted(load)
</script>

<template>
  <main v-loading="loading" class="business-page invitation-page">
    <BusinessHeader title="官网邀请函服务" hint="核对作者资格、测试 PDF 下载或配置会议官网接口"
      :error="problem" :hide-refresh="!problem" @refresh="load" />
    <section v-if="conference && !problem" class="content-grid">
      <div class="main-column">
        <article v-if="conference?.organizer" class="panel">
          <div class="panel-title"><div><h2>服务配置</h2><p>会议ID用于映射独立邀请函服务中的会议数据。</p></div><el-tag :type="config.enabled ? 'success' : 'info'">{{ config.enabled ? '官网已开放' : '官网未开放' }}</el-tag></div>
          <el-form label-position="top">
            <el-form-item label="邀请函服务会议ID"><el-input-number v-model="config.generatorConferenceId" :min="1" :step="1" /></el-form-item>
            <el-form-item label="允许会议官网获取邀请函"><el-switch v-model="config.enabled" active-text="启用" inactive-text="关闭" /></el-form-item>
            <el-form-item label="公开接口密钥">
              <div class="inline-field"><el-input v-model="config.publicApiKey" readonly show-password placeholder="保存配置后自动生成" /><el-button :icon="Refresh" :disabled="!config.publicApiKey" @click="rotateKey">更换</el-button></div>
            </el-form-item>
          </el-form>
          <div class="actions"><el-button type="primary" :loading="saving" @click="save">保存配置</el-button><el-button v-if="config.adminUrl" :icon="Link" @click="openAdmin">打开模板管理器</el-button></div>
        </article>

        <article class="panel">
          <div class="panel-title"><div><h2>邀请资格核对</h2><p>使用作者名和文章 ID 核对本会议录用记录。</p></div></div>
          <div class="test-grid"><el-input v-model="testForm.authorName" placeholder="作者名" /><el-input v-model="testForm.paperId" placeholder="文章ID" /></div>
          <div class="actions"><el-button :loading="testing" @click="testEligibility">核对资格</el-button><el-button v-if="conference?.organizer" type="primary" :loading="downloading" @click="testDownload">测试下载PDF</el-button></div>
          <div v-if="testResult" class="test-result" :class="{ success: testResult.eligible }">
            <strong>{{ testResult.eligible ? '已录用' : '未找到匹配记录' }}</strong><span v-if="testResult.paperTitle">{{ testResult.paperTitle }}</span>
          </div>
        </article>
      </div>

      <aside v-if="conference?.organizer" class="side-column">
        <article class="panel api-panel">
          <h2>官网API</h2>
          <p>官网请求必须携带 <code>X-Invitation-Key</code> 请求头。</p>
          <label>录用查询</label><div class="copy-row"><code>{{ eligibilityUrl }}</code><el-button text :icon="CopyDocument" @click="copy(eligibilityUrl)" /></div>
          <label>下载PDF</label><div class="copy-row"><code>{{ pdfUrl }}</code><el-button text :icon="CopyDocument" @click="copy(pdfUrl)" /></div>
          <label>请求体</label><pre>{
  "authorName": "作者姓名",
  "paperId": "文章ID"
}</pre>
        </article>
        <article class="panel code-panel">
          <div class="panel-title compact"><h2>网页调用代码</h2><el-button text :icon="CopyDocument" @click="copy(websiteSnippet)">复制</el-button></div>
          <pre>{{ websiteSnippet }}</pre>
        </article>
      </aside>
    </section>
  </main>
</template>

<style scoped>
.invitation-page{min-height:calc(100vh - 56px);padding:28px;background:#f4f7fb;color:#17243a}.page-header{max-width:1240px;margin:0 auto 22px;display:flex;gap:16px;align-items:center}.title-icon{display:grid;place-items:center;width:48px;height:48px;border-radius:13px;background:#e8f0ff;color:#315fce;font-size:24px}.page-header p,.page-header span{margin:0;color:#69778d;font-size:13px}.page-header h1{margin:2px 0 4px;font-size:27px}.content-grid{max-width:1240px;margin:auto;display:grid;grid-template-columns:minmax(0,1.15fr) minmax(340px,.85fr);gap:18px}.main-column,.side-column{display:grid;gap:18px;align-content:start}.panel{background:#fff;border:1px solid #dde5ef;border-radius:13px;padding:22px;box-shadow:0 6px 22px rgba(38,55,83,.05)}.panel h2{margin:0;font-size:18px}.panel p{color:#66758b;font-size:13px;line-height:1.65}.panel-title{display:flex;justify-content:space-between;gap:18px;align-items:flex-start;margin-bottom:18px}.panel-title p{margin:5px 0 0}.panel-title.compact{align-items:center}.inline-field{display:flex;width:100%;gap:9px}.actions{display:flex;gap:10px;flex-wrap:wrap}.test-grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-bottom:14px}.test-result{display:flex;gap:12px;align-items:center;margin-top:16px;padding:12px;border-radius:8px;background:#fff7e8;color:#906100}.test-result.success{background:#edf8f2;color:#256b49}.api-panel label{display:block;margin-top:16px;font-size:12px;font-weight:700;color:#4b5d76}.copy-row{display:flex;align-items:center;gap:6px;margin-top:5px}.copy-row code{flex:1;overflow-wrap:anywhere;background:#f3f6fa;padding:9px;border-radius:6px;font-size:12px}.panel code{background:#f1f4f8;padding:2px 5px;border-radius:4px}.panel pre{white-space:pre-wrap;overflow-wrap:anywhere;background:#101827;color:#dce7f7;border-radius:9px;padding:14px;font:12px/1.6 ui-monospace,Consolas,monospace}.code-panel pre{max-height:430px;overflow:auto}@media(max-width:900px){.invitation-page{padding:18px 14px}.content-grid{grid-template-columns:1fr}.test-grid{grid-template-columns:1fr}}@media(max-width:560px){.inline-field{align-items:stretch;flex-direction:column}.panel{padding:17px}.page-header h1{font-size:23px}}
</style>
