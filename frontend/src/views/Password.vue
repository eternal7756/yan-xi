<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const router = useRouter()
const form = ref({ oldPassword: '', newPassword: '', confirm: '' })

async function submit() {
  const f = form.value
  if (!f.newPassword) { ElMessage.error('请输入新密码'); return }
  if (f.newPassword.length < 6 || f.newPassword.length > 20) { ElMessage.error('密码长度需在 6~20 位之间'); return }
  if (f.newPassword !== f.confirm) { ElMessage.error('两次输入的新密码不一致'); return }
  if (f.oldPassword && f.oldPassword === f.newPassword) { ElMessage.error('新密码不能与原密码相同'); return }
  try {
    // oldPassword 为空串时后端视为首次设置，不做原密码校验
    await api.changePassword({ oldPassword: f.oldPassword, newPassword: f.newPassword })
    ElMessage.success('密码已保存，下次可用密码登录')
    setTimeout(() => router.push('/profile'), 600)
  } catch (e: any) { ElMessage.error(e?.message || '保存失败') }
}
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">修改密码</div>
    </div></div>
    <div class="yx-content" style="padding: 18px">
      <div style="background:#F0FDFA;border-radius:10px;padding:12px;font-size:13px;color:#555;line-height:1.7;margin-bottom:12px">
        · 首次设置密码：原密码留空即可（验证码注册的用户本来没有密码）。<br>
        · 再次修改：必须填写原密码，防止账号被盗后被直接篡改。
      </div>
      <div style="background:#fff;border-radius:12px;padding:16px">
        <input v-model="form.oldPassword" type="password" placeholder="原密码（首次设置可留空）" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
        <input v-model="form.newPassword" type="password" placeholder="新密码（6~20位）" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
        <input v-model="form.confirm" type="password" placeholder="确认新密码" style="width:100%;padding:12px;margin-bottom:16px;border:1px solid #ddd;border-radius:8px">
        <button @click="submit" style="width:100%;padding:12px;border:0;border-radius:8px;background:#0F766E;color:#fff">保存</button>
        <div style="text-align:center;margin-top:12px;font-size:12px;color:#0F766E;cursor:pointer" @click="router.push('/password-reset')">忘记原密码？重置密码</div>
      </div>
    </div>
  </div>
</template>
