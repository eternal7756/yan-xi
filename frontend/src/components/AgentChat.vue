<script setup lang="ts">
import { ref, onMounted, nextTick } from 'vue'

interface Msg { role: 'ai' | 'me'; text: string; retry?: boolean }

const open = ref(false)
const msgs = ref<Msg[]>([])
const input = ref('')
const sending = ref(false)
const bodyEl = ref<HTMLElement | null>(null)
const inputEl = ref<HTMLInputElement | null>(null)

// sid 不能模块初始化时固定：AgentChat 常驻 App.vue 不卸载，退出登录清 sid 后同一页面重新登录
// 会沿用旧 sid。改为每次提问时读取（函数 getSid）。
function getSid(): string {
  let s = sessionStorage.getItem('yanxi_agent_sid')
  if (!s) {
    s = 'web-' + Math.random().toString(36).slice(2, 10)
    sessionStorage.setItem('yanxi_agent_sid', s)
  }
  return s
}
const myLoc = ref<{ lat?: number; lng?: number }>({})

function fetchLocation() {
  if (!navigator.geolocation) return
  navigator.geolocation.getCurrentPosition(
    (pos) => { myLoc.value = { lat: pos.coords.latitude, lng: pos.coords.longitude } },
    () => { /* 拒绝定位则用后端默认城市中心 */ },
    { timeout: 3000 },
  )
}
onMounted(fetchLocation)

function scrollBottom() {
  nextTick(() => { if (bodyEl.value) bodyEl.value.scrollTop = bodyEl.value.scrollHeight })
}

// 流式请求：优先 BFF，失败直连 Agent；用原生 fetch 读 ReadableStream 实现逐字输出。
// 不用 axios：避免全局业务拦截器把流式正文当 JSON 误判。
function streamChat(url: string, payload: any, token: string | null, onChunk: (t: string) => void): Promise<string> {
  return new Promise((resolve, reject) => {
    const headers: Record<string, string> = { 'Content-Type': 'application/json' }
    if (token) headers.authorization = token
    const ctrl = new AbortController()
    const timer = setTimeout(() => ctrl.abort(), 120000)
    fetch(url, { method: 'POST', headers, body: JSON.stringify(payload), signal: ctrl.signal })
      .then(async (resp) => {
        if (resp.status === 429) {
          clearTimeout(timer)
          const txt = await resp.text()
          let msg = '发言太快啦，请稍候再发~'
          try { const j = JSON.parse(txt); if (j?.detail) msg = j.detail } catch { /* ignore */ }
          reject(new Error('RATE:' + msg))
          return
        }
        if (!resp.ok || !resp.body) { clearTimeout(timer); reject(new Error('http ' + resp.status)); return }
        const reader = resp.body.getReader()
        const decoder = new TextDecoder()
        let acc = ''
        const pump = (): Promise<void> => reader.read().then((r) => {
          if (r.done) { clearTimeout(timer); resolve(acc); return }
          acc += decoder.decode(r.value, { stream: true })  // 增量解码，避免切断半个汉字
          onChunk(acc)
          scrollBottom()
          return pump()
        })
        return pump()
      })
      .catch((e) => { clearTimeout(timer); reject(e) })
  })
}

function looksLikeError(t: string) {
  if (!t || !t.trim()) return true
  const s = t.trim()
  if (s[0] === '{') return /"detail"|"success"\s*:\s*false|Field required|errorMsg/.test(s)
  // BFF 把 Agent 的 429/422/500 吞成 HTTP 200 + 固定纯文本提示，也要识别为错误以触发降级通道。
  // 注意：必须整段就是错误提示才判错——正常回答里可能包含"请先登录"等词（如解释规则），
  // 若用普通 test 会误判，把真实回答当错误丢弃。
  return /^（?(AI 助手暂时不可用|助手开小差了)[，,）\s]/.test(s)
}

async function streamWithFallback(q: string, onChunk: (t: string) => void): Promise<string> {
  const token = sessionStorage.getItem('token')
  const loc = myLoc.value
  const currentSid = getSid()  // 每次提问读取，退出登录清了会生成新 sid
  const bffBody = { session_id: currentSid, sessionId: currentSid, message: q, lat: loc.lat, lng: loc.lng }
  // 直连 8000 时 token 必须放 body：Agent 的 ChatReq.token 只从 body 读
  const directBody = token
    ? { session_id: currentSid, message: q, lat: loc.lat, lng: loc.lng, token }
    : { session_id: currentSid, message: q, lat: loc.lat, lng: loc.lng }
  const tryOnce = async () => {
    try {
      const t = await streamChat('/api/agent/chat/stream', bffBody, token, onChunk)
      if (looksLikeError(t)) throw new Error('bff-bad')
      return t
    } catch {
      const t = await streamChat('http://127.0.0.1:8000/chat/stream', directBody, token, onChunk)
      if (looksLikeError(t)) throw new Error('direct-bad')
      return t
    }
  }
  try { return await tryOnce() } catch { return await tryOnce() }  // 弱网中断自动重试一次
}

function toggle() {
  open.value = !open.value
  if (open.value) {
    nextTick(() => inputEl.value?.focus())
    fetchLocation()
    if (msgs.value.length === 0) {
      msgs.value.push({ role: 'ai', text: '你好，我是研席 AI 助手 👋\n可以帮你查附近学习空间、答疑平台规则，也能查你的预约、签到等（需登录）。' })
    }
  }
}

async function send(qRaw?: string) {
  const q = (qRaw ?? input.value).trim()
  if (!q || sending.value) return
  msgs.value.push({ role: 'me', text: q })
  input.value = ''
  sending.value = true
  msgs.value.push({ role: 'ai', text: '', retry: false })
  // 关键：必须取 push 后的响应式代理对象，闭包持有原始对象写 text 不会触发视图更新（流式失效）
  const ai = msgs.value[msgs.value.length - 1]
  scrollBottom()
  let started = false

  const onChunk = (t: string) => {
    // 正常回答不会以 { 开头；疑似错误体先保持"思考中"，等判定后走备用通道
    if (!started && t.trim().startsWith('{')) return
    if (!started) { started = true }
    ai.text = t.replace(/^\s+/, '')
    scrollBottom()
  }

  const run = async () => {
    ai.retry = false
    ai.text = ''
    started = false
    try {
      const text = await streamWithFallback(q, onChunk)
      ai.text = text.replace(/^\s+/, '')
      scrollBottom()
    } catch (err: any) {
      ai.retry = true
      if (err?.message?.startsWith('RATE:')) ai.text = err.message.slice(5)
      else if (!started) ai.text = '（助手开小差了，点此重试）'
      else ai.text += '\n（回答中断，点此重试）'
    } finally {
      sending.value = false
    }
  }
  await run()
}

function retry(msg: Msg) {
  if (sending.value) return  // 防连点并发
  // 重试只重跑最后一条 AI，不重复 me 气泡：找到上一条 me 的问题
  const idx = msgs.value.indexOf(msg)
  const prev = msgs.value[idx - 1]
  if (prev?.role === 'me') { msg.retry = false; sendSilently(prev.text, msg) }
}
async function sendSilently(q: string, ai: Msg) {
  sending.value = true
  ai.text = ''  // 清掉旧文本（"开小差/中断"提示），避免残留
  let started = false
  const onChunk = (t: string) => {
    if (!started && t.trim().startsWith('{')) return
    started = true
    ai.text = t.replace(/^\s+/, '')
    scrollBottom()
  }
  try {
    const text = await streamWithFallback(q, onChunk)
    ai.text = text.replace(/^\s+/, '')
  } catch (err: any) {
    ai.retry = true
    if (err?.message?.startsWith('RATE:')) ai.text = err.message.slice(5)
    else ai.text += '\n（回答中断，点此重试）'
  } finally { sending.value = false }
}

const chips = ['附近有什么学习空间？', '研席的券能叠加使用吗？', '我连续签到几天了？', '查一下我的预约记录']
</script>

<template>
  <div class="ya-root">
    <div v-if="open" class="ya-panel">
      <div class="ya-header">
        <span>🤖 研席 AI 助手</span>
        <span class="ya-close" @click="open = false">×</span>
      </div>
      <div ref="bodyEl" class="ya-body">
        <div v-for="(m, i) in msgs" :key="i" class="ya-msg" :class="m.role">
          <div v-if="m.role === 'ai'" class="ya-avatar">🤖</div>
          <div class="ya-bubble">
            <span>{{ m.text || '•••' }}</span>
            <span v-if="m.retry" class="ya-retry" @click="retry(m)">↻ 重试</span>
          </div>
        </div>
      </div>
      <div class="ya-chips">
        <span v-for="c in chips" :key="c" class="ya-chip" @click="send(c)">{{ c.slice(0, 6) }}</span>
      </div>
      <div class="ya-input">
        <input ref="inputEl" v-model="input" placeholder="问点什么，比如：附近的自习室" @keydown.enter.prevent="send()">
        <button :disabled="sending" @click="send()">发送</button>
      </div>
    </div>
    <div class="ya-fab" @click="toggle">💬</div>
  </div>
</template>

<style scoped>
.ya-root { position: fixed; right: 16px; bottom: 74px; z-index: 9999; font-family: -apple-system, "Microsoft YaHei", sans-serif; }
.ya-fab { width: 52px; height: 52px; border-radius: 50%; background: #0F766E; color: #fff; display: flex;
  align-items: center; justify-content: center; font-size: 24px; cursor: pointer; box-shadow: 0 6px 18px rgba(15,118,110,.45); }
.ya-panel { position: absolute; right: 0; bottom: 64px; width: 340px; max-width: calc(100vw - 32px); height: 460px;
  max-height: calc(100vh - 110px); background: #fff; border-radius: 16px; overflow: hidden;
  box-shadow: 0 12px 40px rgba(0,0,0,.22); display: flex; flex-direction: column; }
.ya-header { background: #0F766E; color: #fff; padding: 12px 14px; display: flex; align-items: center;
  justify-content: space-between; font-size: 15px; font-weight: 600; }
.ya-close { cursor: pointer; font-size: 20px; }
.ya-body { flex: 1; overflow-y: auto; padding: 12px; background: #F7F8FA; }
.ya-msg { margin-bottom: 10px; display: flex; }
.ya-msg.ai { justify-content: flex-start; align-items: flex-start; }
.ya-msg.me { justify-content: flex-end; }
.ya-avatar { flex: 0 0 30px; width: 30px; height: 30px; border-radius: 50%; margin-right: 8px;
  background: #0F766E; color: #fff; display: flex; align-items: center; justify-content: center; font-size: 14px; }
.ya-bubble { max-width: 80%; padding: 9px 12px; border-radius: 12px; font-size: 14px; line-height: 1.5;
  word-break: break-word; white-space: pre-wrap; }
.ya-msg.ai .ya-bubble { background: #fff; color: #1F2937; border: 1px solid #E5E7EB; border-top-left-radius: 3px; }
.ya-msg.me .ya-bubble { background: #0F766E; color: #fff; border-top-right-radius: 3px; }
.ya-retry { margin-left: 6px; color: #0F766E; cursor: pointer; text-decoration: underline; }
.ya-chips { display: flex; flex-wrap: wrap; gap: 6px; padding: 8px 10px 0; background: #F7F8FA; }
.ya-chip { font-size: 12px; color: #0F766E; background: #ECFDF5; border: 1px solid #A7F3D0;
  border-radius: 999px; padding: 4px 10px; cursor: pointer; }
.ya-input { display: flex; gap: 8px; padding: 10px; border-top: 1px solid #EEE; background: #fff; }
.ya-input input { flex: 1; border: 1px solid #E5E7EB; border-radius: 10px; padding: 8px 10px; font-size: 14px; outline: none; }
.ya-input button { border: 0; background: #0F766E; color: #fff; border-radius: 10px; padding: 0 14px; font-size: 14px; cursor: pointer; }
.ya-input button:disabled { opacity: .5; }
</style>
