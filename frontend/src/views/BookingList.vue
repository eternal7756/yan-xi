<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const router = useRouter()
const bookings = ref<any[]>([])
const code = ref('')

const STATUS: Record<number, string> = {
  1: '待支付', 2: '已支付', 3: '已核销', 4: '已取消', 7: '已过期',
}

function fmtTime(t: any) {
  if (!t) return ''
  if (Array.isArray(t)) {
    const [y, m, d, h, mi] = t
    const p = (x: number) => String(x).padStart(2, '0')
    return `${y}-${p(m)}-${p(d)} ${p(h)}:${p(mi)}`
  }
  return t
}

async function queryBookings() {
  try { bookings.value = (await api.myBookings()) || [] } catch { bookings.value = [] }
}
async function pay(id: string) {
  try {
    const data = await api.pay(id)
    ElMessage.success((data as string) || '支付成功')
    queryBookings()
  } catch (e: any) { ElMessage.error(e?.message || '支付失败') }
}
async function verify(verifyCode?: string) {
  const target = (verifyCode ?? code.value ?? '').trim()
  if (!target) { ElMessage.error('请输入核销码'); return }
  try {
    const data = await api.verify(target)
    ElMessage.success((data as string) || '核销成功')
    code.value = ''
    queryBookings()
  } catch (e: any) { ElMessage.error(e?.message || '核销失败') }
}

onMounted(() => {
  if (!sessionStorage.getItem('token')) {
    ElMessage.error('请先登录')
    setTimeout(() => router.push({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } }), 500)
    return
  }
  queryBookings()
})
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">我的预约</div>
    </div></div>
    <div class="yx-content" style="padding: 14px">
      <div style="font-size:15px;font-weight:600;margin-bottom:10px">到店核销</div>
      <div style="display:flex;gap:8px;margin-bottom:14px">
        <input v-model="code" placeholder="输入核销码，如 YX123456" style="flex:1;padding:8px;border:1px solid #ddd;border-radius:8px">
        <button @click="verify()" style="padding:8px 14px;border:0;border-radius:8px;background:#0F766E;color:#fff">核销</button>
      </div>
      <div v-for="b in bookings" :key="b.id" style="background:#fff;border-radius:12px;padding:12px;margin-bottom:8px">
        <div style="display:flex;gap:10px">
          <img :src="b.spaceImage || '/imgs/spaces/sp1.svg'" style="width:70px;height:70px;object-fit:cover;border-radius:8px">
          <div style="flex:1;min-width:0">
            <div style="font-size:15px;font-weight:700">{{ b.spaceName || '学习空间' }}</div>
            <div style="color:#666;font-size:12px;margin-top:4px">{{ b.slotTitle || '已抢座位' }}</div>
            <div style="color:#999;font-size:12px;margin-top:4px">下单：{{ fmtTime(b.createTime) }} · {{ STATUS[b.status] || b.status }}</div>
          </div>
        </div>
        <div v-if="b.status === 1" style="margin-top:8px">
          <div style="color:#999;font-size:12px">请在 10 分钟内完成支付，超时座位将自动释放</div>
          <button @click="pay(b.id)" style="margin-top:6px;padding:6px 12px;border:0;border-radius:6px;background:#0F766E;color:#fff">去支付</button>
        </div>
        <div v-else-if="b.status === 2" style="margin-top:8px;font-size:13px">
          <span style="color:#888">核销码　</span><span style="font-weight:700;letter-spacing:1px">{{ b.verifyCode }}</span>
          <button @click="verify(b.verifyCode)" style="margin-left:10px;padding:5px 10px;border:0;border-radius:6px;background:#0F766E;color:#fff">核销</button>
        </div>
        <div v-else-if="b.useTime" style="color:#888;font-size:12px;margin-top:6px">核销时间：{{ fmtTime(b.useTime) }}</div>
      </div>
      <div v-if="bookings.length === 0" style="color:#888;text-align:center;padding:20px">🎟️ 还没有预约，去空间详情页预约一个座位吧</div>
    </div>
  </div>
</template>

