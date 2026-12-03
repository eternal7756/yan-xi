<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const router = useRouter()
const user = ref<any>({})
const info = ref<any>({})
const form = ref({ nickName: '', icon: '', introduce: '', gender: '', city: '' })

function fill() {
  form.value.nickName = user.value.nickName || ''
  form.value.icon = user.value.icon || ''
  form.value.introduce = info.value.introduce || ''
  // UserInfo.gender 是 Boolean：false=男 true=女
  form.value.gender = info.value.gender == null ? '' : (info.value.gender ? '女' : '男')
  form.value.city = info.value.city || ''
}

onMounted(async () => {
  try {
    const data: any = await api.me()
    user.value = data || {}
    try {
      const d: any = await api.userInfo(user.value.id)
      info.value = d || {}
    } catch { /* 详细资料可能为空 */ }
    fill()
  } catch { router.replace({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } }) }
})

async function save() {
  const gender = form.value.gender === '女' ? true : (form.value.gender === '男' ? false : null)
  try {
    await Promise.all([
      api.saveUserBase({ nickName: form.value.nickName, icon: form.value.icon }),
      api.saveUserDetail({ city: form.value.city, introduce: form.value.introduce, gender }),
    ])
    ElMessage.success('资料已保存到云端')
    setTimeout(() => router.push('/profile'), 400)
  } catch (e: any) { ElMessage.error('保存失败：' + (e?.message || '')) }
}
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">编辑资料</div>
    </div></div>
    <div class="yx-content" style="padding: 18px">
      <div style="background:#fff;border-radius:12px;padding:16px;display:flex;flex-direction:column;align-items:center;gap:8px;margin-bottom:12px">
        <img :src="form.icon || '/imgs/icons/default-avatar.svg'" style="width:64px;height:64px;border-radius:50%;object-fit:cover">
        <div style="color:#999;font-size:12px">头像支持粘贴图片链接</div>
      </div>
      <div style="background:#fff;border-radius:12px;padding:16px">
        <div style="margin-bottom:12px">
          <label style="display:block;font-size:12px;color:#888;margin-bottom:4px">昵称</label>
          <input v-model="form.nickName" style="width:100%;padding:10px;border:1px solid #ddd;border-radius:8px">
        </div>
        <div style="margin-bottom:12px">
          <label style="display:block;font-size:12px;color:#888;margin-bottom:4px">头像 URL</label>
          <input v-model="form.icon" style="width:100%;padding:10px;border:1px solid #ddd;border-radius:8px">
        </div>
        <div style="margin-bottom:12px">
          <label style="display:block;font-size:12px;color:#888;margin-bottom:4px">城市</label>
          <input v-model="form.city" style="width:100%;padding:10px;border:1px solid #ddd;border-radius:8px">
        </div>
        <div style="margin-bottom:12px">
          <label style="display:block;font-size:12px;color:#888;margin-bottom:4px">性别</label>
          <select v-model="form.gender" style="width:100%;padding:10px;border:1px solid #ddd;border-radius:8px">
            <option value="">保密</option><option value="男">男</option><option value="女">女</option>
          </select>
        </div>
        <div style="margin-bottom:16px">
          <label style="display:block;font-size:12px;color:#888;margin-bottom:4px">简介</label>
          <textarea v-model="form.introduce" rows="3" placeholder="一句话介绍自己" style="width:100%;padding:10px;border:1px solid #ddd;border-radius:8px"></textarea>
        </div>
        <button @click="save" style="width:100%;padding:12px;border:0;border-radius:8px;background:#0F766E;color:#fff">保存</button>
        <div style="text-align:center;color:#999;font-size:12px;margin-top:8px">保存后即时同步到云端</div>
      </div>
    </div>
  </div>
</template>
