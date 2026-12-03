<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
let codeTimer: ReturnType<typeof setInterval> | null = null
let codeTimeout: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (codeTimer) clearInterval(codeTimer)
  if (codeTimeout) clearTimeout(codeTimeout)
})
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const route = useRoute()
const router = useRouter()
const mode = ref<'code' | 'pwd'>('code')
const agree = ref(false)
const disabled = ref(false)
const codeBtnMsg = ref('获取验证码')
const form = ref({ phone: '', code: '', password: '' })

async function login() {
  if (!agree.value) { ElMessage.error('请先同意用户协议'); return }
  if (!form.value.phone) { ElMessage.error('请输入手机号'); return }
  const payload: any = { phone: form.value.phone }
  if (mode.value === 'code') {
    if (!form.value.code) { ElMessage.error('请输入验证码'); return }
    payload.code = form.value.code
  } else {
    if (!form.value.password) { ElMessage.error('请输入密码'); return }
    payload.password = form.value.password
  }
  try {
    const data = await api.login(payload)
    if (data) sessionStorage.setItem('token', data as string)
    let back = route.query.redirect as string
    if (back) {
      // Vue Router 已解码 query，不要再 decodeURIComponent（含 % 的参数会二次解码出错）
      back = back.replace(/\/([a-z-]+)\.html/g, '/$1')  // 兼容老式 .html 路径
      // 只接受站内路径，防开放重定向
      if (!back.startsWith('/') || back.startsWith('//')) back = '/'
    }
    router.replace(back || '/')
  } catch (e: any) { ElMessage.error(e?.message || '登录失败') }
}

async function sendCode() {
  if (!form.value.phone) { ElMessage.error('手机号不能为空'); return }
  try {
    await api.sendCode(form.value.phone)
    ElMessage.success('验证码已发送')
  } catch (e: any) { ElMessage.error(e?.message || '发送失败') }
  disabled.value = true
  let i = 60
  codeBtnMsg.value = `${i--} 秒后重发`
  codeTimer = setInterval(() => { codeBtnMsg.value = `${i--} 秒后重发` }, 1000)
  codeTimeout = setTimeout(() => { disabled.value = false; if (codeTimer) clearInterval(codeTimer); codeBtnMsg.value = '获取验证码' }, 59000)
}

function goReset() { router.push('/password-reset') }
function goBack() { router.replace('/') }
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="goBack" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">登录研席</div>
    </div></div>
    <div class="yx-content" style="padding: 24px 18px">
      <div style="display:flex;flex-direction:column;align-items:center;gap:8px;margin-bottom:24px">
        <div style="width:64px;height:64px;border-radius:18px;background:#0F766E;display:flex;align-items:center;justify-content:center">
          <svg width="34" height="34" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2"><path d="M4 5 L12 9 L20 5 L20 19 L12 23 L4 19 Z"/><path d="M12 9 L12 23"/></svg>
        </div>
        <div style="font-size:18px;font-weight:700">研席</div>
        <div style="font-size:12px;color:#888">专注每一段深度学习时光</div>
      </div>
      <div style="display:flex;gap:16px;margin-bottom:20px">
        <span @click="mode='code'" :style="{color: mode==='code' ? '#0F766E':'#999',cursor:'pointer',fontWeight:mode==='code'?600:400}">验证码登录</span>
        <span @click="mode='pwd'" :style="{color: mode==='pwd' ? '#0F766E':'#999',cursor:'pointer',fontWeight:mode==='pwd'?600:400}">密码登录</span>
      </div>
      <input v-model="form.phone" placeholder="手机号" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
      <div v-if="mode==='code'" style="display:flex;gap:8px;margin-bottom:12px">
        <input v-model="form.code" placeholder="验证码" style="flex:1;padding:12px;border:1px solid #ddd;border-radius:8px">
        <button :disabled="disabled" @click="sendCode" style="padding:0 12px;border:0;border-radius:8px;background:#0F766E;color:#fff">{{ codeBtnMsg }}</button>
      </div>
      <input v-else v-model="form.password" type="password" placeholder="密码" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
      <div style="display:flex;align-items:center;gap:6px;font-size:12px;margin-bottom:16px">
        <input type="checkbox" v-model="agree"> 我已阅读并同意《研席用户协议》《隐私政策》等条款
        <span @click="goReset" style="margin-left:auto;color:#0F766E;cursor:pointer">忘记密码？</span>
      </div>
      <button @click="login" style="width:100%;padding:14px;border:0;border-radius:8px;background:#0F766E;color:#fff;font-size:15px">登录</button>
      <div style="text-align:center;color:#aaa;font-size:11px;margin-top:12px">未注册手机号验证后自动建号</div>
    </div>
  </div>
</template>

