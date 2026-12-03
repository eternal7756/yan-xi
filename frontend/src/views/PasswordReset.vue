<script setup lang="ts">
import { ref, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
let codeTimer: ReturnType<typeof setInterval> | null = null
let codeTimeout: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  if (codeTimer) clearInterval(codeTimer)
  if (codeTimeout) clearTimeout(codeTimeout)
})
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const router = useRouter()
const disabled = ref(false)
const codeBtnMsg = ref('获取验证码')
const form = ref({ phone: '', code: '', newPassword: '' })

async function submit() {
  const f = form.value
  if (!f.phone) { ElMessage.error('请输入手机号'); return }
  if (!f.code) { ElMessage.error('请输入验证码'); return }
  if (!f.newPassword) { ElMessage.error('请输入新密码'); return }
  if (f.newPassword.length < 6 || f.newPassword.length > 20) { ElMessage.error('密码长度需在 6~20 位之间'); return }
  try {
    await api.resetPassword({ phone: f.phone, code: f.code, newPassword: f.newPassword })
    ElMessage.success('密码已重置，请用新密码登录')
    setTimeout(() => router.replace('/login'), 800)
  } catch (e: any) { ElMessage.error(e?.message || '重置失败') }
}

async function sendCode() {
  if (!form.value.phone) { ElMessage.error('手机号不能为空'); return }
  try { await api.sendCode(form.value.phone); ElMessage.success('验证码已发送') }
  catch (e: any) { ElMessage.error(e?.message || '发送失败') }
  disabled.value = true
  let i = 60
  codeBtnMsg.value = `${i--} 秒后重发`
  codeTimer = setInterval(() => { codeBtnMsg.value = `${i--} 秒后重发` }, 1000)
  codeTimeout = setTimeout(() => { disabled.value = false; if (codeTimer) clearInterval(codeTimer); codeBtnMsg.value = '获取验证码' }, 59000)
}
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.replace('/login')" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">重置密码</div>
    </div></div>
    <div class="yx-content" style="padding: 18px">
      <div style="background:#F0FDFA;border-radius:10px;padding:12px;font-size:13px;color:#555;line-height:1.7;margin-bottom:12px">
        忘记原密码时，用手机号接收验证码即可设置新密码（该接口免登录）。
      </div>
      <div style="background:#fff;border-radius:12px;padding:16px">
        <input v-model="form.phone" placeholder="手机号" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
        <div style="display:flex;gap:8px;margin-bottom:12px">
          <input v-model="form.code" placeholder="验证码" style="flex:1;padding:12px;border:1px solid #ddd;border-radius:8px">
          <button :disabled="disabled" @click="sendCode" style="padding:0 12px;border:0;border-radius:8px;background:#0F766E;color:#fff">{{ codeBtnMsg }}</button>
        </div>
        <input v-model="form.newPassword" type="password" placeholder="新密码（6~20位）" style="width:100%;padding:12px;margin-bottom:16px;border:1px solid #ddd;border-radius:8px">
        <button @click="submit" style="width:100%;padding:12px;border:0;border-radius:8px;background:#0F766E;color:#fff">重置密码</button>
      </div>
    </div>
  </div>
</template>
