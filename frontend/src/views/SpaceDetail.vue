<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

interface Slot {
  id: number
  title: string
  stock?: number
  slotDate?: string
  slotStart?: string
  slotEnd?: string
  beginTime?: string
  endTime?: string
}

const route = useRoute()
const router = useRouter()
const space = ref<any>({ images: [] })
const slots = ref<Slot[]>([])
const idx = ref(0)
const hot = ref<number | null>(null)

const curImg = computed(() => space.value.images?.length ? space.value.images[idx.value] : '')
const id = computed(() => route.query.id as string)

function fmtSlot(v: Slot) {
  if (v.slotDate && v.slotStart && v.slotEnd) {
    const d = new Date(v.slotDate)
    const md = `${d.getMonth() + 1}月${d.getDate()}日`
    const hm = (t: string) => String(t).slice(0, 5)
    return `${md} ${hm(v.slotStart)}–${hm(v.slotEnd)}`
  }
  return v.title || '可预约时段'
}
function isNotBegin(v: Slot) { return v.beginTime && new Date(v.beginTime).getTime() > Date.now() }
function isEnd(v: Slot) { return v.endTime && new Date(v.endTime).getTime() < Date.now() }

async function querySpaceById() {
  try {
    const data: any = await api.spaceDetail(id.value)
    data.images = (data.images || '').split(',').filter(Boolean)
    space.value = data
  } catch (e: any) { ElMessage.error(e?.message || '加载失败') }
}
async function querySlots() {
  try { slots.value = (await api.slotsOfSpace(id.value)) || [] } catch { /* 忽略 */ }
}
async function queryHot() {
  if (!id.value) return
  try { hot.value = await api.spaceHot(id.value) as number } catch { /* 忽略 */ }
}

async function reserve(v: Slot) {
  const token = sessionStorage.getItem('token')
  if (!token) { ElMessage.error('请先登录'); setTimeout(() => router.push({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } }), 300); return }
  if (isNotBegin(v)) { ElMessage.error('抢座尚未开始'); return }
  if (isEnd(v)) { ElMessage.error('抢座已结束'); return }
  if ((v.stock || 0) < 1) { ElMessage.error('该时段已约满'); return }
  try {
    const data = await api.reserve(v.id)
    ElMessage.success(`抢座成功，预约号：${data}`)
  } catch (e: any) { ElMessage.error(e?.message || '抢座失败') }
}
function reserveFirst() {
  const v = slots.value.find((s) => (s.stock || 0) >= 1 && !isNotBegin(s) && !isEnd(s))
  if (v) reserve(v)
  else ElMessage.info('该空间暂无可抢座的时段')
}

function goHome() { router.push('/') }
function goMoment() { router.push('/moment-edit') }
function share() { ElMessage.info('可复制链接分享给同学') }

onMounted(() => { querySpaceById(); querySlots(); queryHot() })
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">{{ space.name || '空间详情' }}</div>
      <span @click="share" style="cursor:pointer">分享</span>
    </div></div>
    <div class="yx-content" style="padding: 0 14px">
      <img v-if="curImg" :src="curImg" style="width:100%;height:200px;object-fit:cover;border-radius:12px">
      <div style="display:flex;gap:6px;margin:10px 0">
        <img v-for="(im, i) in space.images" :key="i" :src="im" @click="idx = i"
             style="width:56px;height:56px;object-fit:cover;border-radius:8px;cursor:pointer"
             :style="{ border: i === idx ? '2px solid #0F766E' : 'none' }">
      </div>
      <h2 style="font-size:18px">{{ space.name }}</h2>
      <p style="color:#666;font-size:13px">评分 {{ ((space.score || 0) / 10).toFixed(1) }}<span v-if="space.comments"> · {{ space.comments }} 条评价</span> · 今日热度 {{ hot ?? '-' }} · ¥{{ space.avgPrice || 0 }}/时</p>
      <div style="display:flex;gap:8px;margin-top:8px">
        <span style="background:#ECFDF5;color:#0F6E56;border-radius:999px;padding:4px 10px;font-size:12px">可预约</span>
        <span v-if="space.avgPrice" style="background:#fff;border:1px solid #A7F3D0;color:#0F6E56;border-radius:999px;padding:4px 10px;font-size:12px">约 ¥{{ space.avgPrice }}/时段</span>
      </div>
      <div style="background:#fff;border-radius:10px;padding:12px;margin:12px 0;font-size:13px">
        <div style="display:flex;justify-content:space-between;align-items:center">
          <span>📍 {{ space.address || '详情地址请联系空间' }}</span>
          <span @click="share" style="color:#0F766E;cursor:pointer;font-size:12px">导航</span>
        </div>
        <div style="color:#888;margin-top:6px">营业时间：{{ space.openHours || '09:00 - 22:00' }}</div>
      </div>
      <div style="background:#fff;border-radius:10px;padding:12px;margin:12px 0;font-size:13px;line-height:1.7">
        <b>空间介绍</b>
        <div style="color:#555;margin-top:6px">位于 {{ space.area || '城市核心区' }} 的 {{ space.name }}，提供安静独立的学习座位、免费 WiFi 与充电插座，适合自习、备考与小组讨论。预约后到店核销即可使用。</div>
      </div>

      <h3 style="font-size:15px;margin:18px 0 10px">可预约时段</h3>
      <div v-for="v in slots" :key="v.id" class="yx-near">
        <div class="yx-near__body">
          <div class="yx-near__title">{{ fmtSlot(v) }}</div>
          <div class="yx-near__meta">{{ v.title }}</div>
          <div class="yx-near__meta">剩 {{ v.stock || 0 }} 座</div>
        </div>
        <button @click="reserve(v)" :disabled="Boolean((v.stock || 0) < 1 || isNotBegin(v) || isEnd(v))"
                style="padding:6px 12px;border:0;border-radius:6px;background:#0F766E;color:#fff">
          {{ (v.stock || 0) < 1 ? '已约满' : (isNotBegin(v) ? '未开始' : (isEnd(v) ? '已结束' : '抢座')) }}
        </button>
      </div>
      <div v-if="slots.length === 0" style="color:#888">暂无可预约时段</div>
      <button @click="reserveFirst" style="width:100%;margin-top:16px;padding:12px;border:0;border-radius:8px;background:#0F766E;color:#fff">立即抢座</button>
    </div>
    <div style="display:flex;gap:10px;padding:10px 14px">
      <button @click="goHome" style="flex:1;padding:10px;border:0;border-radius:8px;background:#fff">首页</button>
      <button @click="goMoment" style="flex:1;padding:10px;border:0;border-radius:8px;background:#fff">发动态</button>
    </div>
  </div>
</template>

