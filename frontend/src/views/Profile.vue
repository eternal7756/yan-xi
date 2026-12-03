<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'
import FootBar from '@/components/FootBar.vue'

const route = useRoute()
const router = useRouter()
const user = ref<any>({})
const info = ref<any>({})
const moments = ref<any[]>([])
const days = ref(0)
const checked = ref(false)
const followed = ref(false)
const isSelf = ref(true)
const viewId = ref<string | null>(null)
const logged = ref(true)

function fmtTime(t: any) {
  if (!t) return ''
  if (Array.isArray(t)) {
    const [y, m, d, h, mi] = t
    const p = (x: number) => String(x).padStart(2, '0')
    return `${y}-${p(m)}-${p(d)} ${p(h)}:${p(mi)}`
  }
  return t
}
function firstN(imgs: string, n: number) { return (imgs || '').split(',').slice(0, n) }

async function queryMe() {
  try {
    const data: any = await api.me()
    user.value = data || {}
    isSelf.value = !viewId.value || String(viewId.value) === String(user.value.id)
    if (isSelf.value) {
      queryInfo(user.value.id); queryMoments(); queryCheckin()
    } else {
      // 他人主页：后端 /user/info/{id} 只返回 UserInfo（无昵称/头像），/user/me 返回的是登录者本人。
      // 不能拿自己的昵称头像冒充对方——清空 user，模板显示中性占位。
      user.value = {}
      queryInfo(viewId.value!); queryFollowState(viewId.value!)
    }
  } catch {
    // 未登录不强制跳登录页，展示登录引导（避免返回死循环）
    logged.value = false
    isSelf.value = !viewId.value
  }
}
async function queryInfo(id: number | string) {
  try {
    const data: any = await api.userInfo(id)
    if (data) info.value = data
    // 本地编辑缓存只属于自己，不能套到他人主页
    if (isSelf.value) {
      const local = JSON.parse(sessionStorage.getItem('yxInfo') || '{}')
      if (local.nickName) user.value.nickName = local.nickName
      if (local.introduce) info.value.introduce = local.introduce
    }
  } catch { /* 忽略 */ }
}
async function queryMoments() {
  try { moments.value = (await api.momentsOfMe()) || [] } catch { /* 忽略 */ }
}
async function queryCheckin() {
  try {
    const data: any = await api.signCount()
    days.value = data || 0
    checked.value = days.value > 0  // 后端连续天数是"从今天往前数"，>0 即今天已打卡
  } catch { /* 忽略 */ }
}
async function checkin() {
  try {
    await api.sign()
    ElMessage.success('打卡成功，继续加油！')
    queryCheckin()  // 重新拉真实天数，不本地 +1（打卡幂等）
  } catch (e: any) { ElMessage.error(e?.message || '打卡失败') }
}
async function queryFollowState(uid: number | string) {
  try { followed.value = Boolean(await api.followState(uid)) } catch { /* 忽略 */ }
}
async function follow() {
  try {
    await api.follow(viewId.value!, !followed.value)
    followed.value = !followed.value
    ElMessage.success(followed.value ? '已关注' : '已取消关注')
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}
async function logout() {
  try { await api.logout() } catch { /* 忽略 */ }
  sessionStorage.removeItem('token')
  sessionStorage.removeItem('yanxi_agent_sid')  // 换账号后 AI 会话上下文不串到下一个用户
  router.replace('/')
}

onMounted(() => { viewId.value = (route.query.userId as string) || null; queryMe() })
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹</span>
      <div class="yx-logo__name" style="flex:1;text-align:center">{{ isSelf ? '我的' : (user.nickName || '用户') }}</div>
      <span v-if="isSelf && logged" @click="logout" style="cursor:pointer" title="退出登录">⏻</span>
    </div></div>
    <div class="yx-content" style="padding: 18px">
      <div @click="router.back()" style="cursor:pointer;color:#0F766E;font-size:13px;margin-bottom:10px">‹ 返回</div>
      <!-- 未登录引导卡片：不强制跳转，用户自己选 -->
      <div v-if="!logged" style="background:#fff;border-radius:12px;padding:24px;text-align:center;margin-top:40px">
        <img src="/imgs/icons/default-avatar.svg" style="width:64px;height:64px;border-radius:50%;object-fit:cover;margin-bottom:12px">
        <div style="font-size:16px;margin-bottom:12px">登录后查看你的预约、签到与动态</div>
        <button @click="router.push({path:'/login',query:{redirect:'/profile'}})"
                style="padding:10px 24px;border:0;border-radius:8px;background:#0F766E;color:#fff">去登录</button>
      </div>
      <template v-else>
        <div style="display:flex;align-items:center;gap:12px">
          <img :src="user.icon || '/imgs/icons/default-avatar.svg'" style="width:60px;height:60px;border-radius:50%;object-fit:cover" alt="">
          <div>
            <div style="font-size:17px;font-weight:600">{{ user.nickName || '研席用户' }}</div>
            <div style="color:#888;font-size:12px">{{ info.introduce || '这个人很懒，什么都没写' }}</div>
          </div>
        </div>
        <div v-if="isSelf && logged" style="display:flex;gap:10px;margin:16px 0">
          <div @click="router.push('/booking-list')" style="flex:1;padding:10px;background:#fff;border-radius:8px;text-align:center;cursor:pointer">
            <div style="font-size:15px;font-weight:700">🎟️ 我的预约</div>
            <div style="color:#999;font-size:11px;margin-top:4px">查看座位与核销码</div>
          </div>
          <div @click="router.push('/password')" style="flex:1;padding:10px;background:#fff;border-radius:8px;text-align:center;cursor:pointer">
            <div style="font-size:15px;font-weight:700">🔑 设置 / 修改密码</div>
            <div style="color:#999;font-size:11px;margin-top:4px">设置后可用密码登录</div>
          </div>
        </div>
        <div style="display:flex;gap:10px;margin-bottom:12px">
          <button v-if="isSelf" @click="router.push('/profile-edit')" style="flex:1;padding:10px;border:0;border-radius:8px;background:#fff">编辑资料</button>
          <button v-else @click="follow" style="flex:1;padding:10px;border:0;border-radius:8px;background:#0F766E;color:#fff">{{ followed ? '已关注' : '关注' }}</button>
        </div>
        <div v-if="isSelf && logged" style="background:#fff;border-radius:12px;padding:14px;margin-bottom:12px">
          <div>已连续打卡 {{ days }} 天，坚持就是胜利</div>
          <button @click="checkin" :disabled="checked" style="margin-top:8px;padding:8px 16px;border:0;border-radius:8px;background:#0F766E;color:#fff">{{ checked ? '今日已打卡' : '今日打卡' }}</button>
        </div>
        <div style="font-size:15px;font-weight:600;margin:16px 0 10px">{{ isSelf ? '我的学习动态' : 'TA 的学习动态' }}</div>
        <div v-for="b in moments" :key="b.id" style="background:#fff;border-radius:12px;padding:12px;margin-bottom:8px" @click="router.push({path:'/moment-detail',query:{id:String(b.id)}})">
          <div style="display:flex;align-items:center;gap:8px">
            <img :src="b.icon || '/imgs/icons/default-avatar.svg'" style="width:30px;height:30px;border-radius:50%;object-fit:cover">
            <div><div style="font-size:13px">{{ b.name }}</div><div style="color:#aaa;font-size:11px">{{ fmtTime(b.createTime) }}</div></div>
          </div>
          <div v-if="b.title" style="font-size:14px;font-weight:600;margin-top:8px">{{ b.title }}</div>
          <div style="font-size:14px;margin-top:6px">{{ (b.content || '').slice(0, 80) }}</div>
          <div v-if="b.images" style="display:flex;gap:6px;margin-top:8px">
            <img v-for="(img, i) in firstN(b.images, 3)" :key="i" :src="img" style="width:60px;height:60px;object-fit:cover;border-radius:6px">
          </div>
          <div style="color:#888;font-size:12px;margin-top:8px">♥ {{ b.liked || 0 }}　💬 {{ b.comments || 0 }}</div>
        </div>
        <div v-if="!moments.length" style="color:#888;text-align:center;padding:16px">📝 {{ isSelf ? '还没有动态，去发布第一条学习记录吧' : 'TA 还没有发布动态' }}</div>
        <button v-if="isSelf" @click="logout" style="width:100%;margin-top:16px;padding:12px;border:0;border-radius:8px;background:#f5f5f5;color:#666">退出登录</button>
      </template>
    </div>
    <FootBar v-if="isSelf" :active="4" />
  </div>
</template>
