<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

interface Space {
  id: number
  name: string
  images?: string
  score?: number
  sold?: number
  avgPrice?: number
  area?: string
  address?: string
}

const route = useRoute()
const router = useRouter()
const types = ref<any[]>([])
const spaces = ref<Space[]>([])
const typeId = ref<number | null>(null)
const typeName = ref('学习空间')
const kw = ref('')
const sort = ref('')
const current = ref(1)
const loading = ref(false)
const finished = ref(false)
const kwInput = ref<HTMLInputElement | null>(null)

function focusKw() { kwInput.value?.focus() }
function firstImg(imgs?: string) { return (imgs || '').split(',')[0] }

async function queryTypes() {
  try { types.value = (await api.spaceTypes()) || [] } catch { /* 忽略 */ }
}

async function querySpaces(reset: boolean) {
  // reset（切分类/搜索/下拉刷新）时必须放行，否则滚动到底 finished=true 后再筛选无法刷新
  if (!reset && (loading.value || finished.value)) return
  if (loading.value && reset) return
  loading.value = true
  if (reset) { current.value = 1; spaces.value = []; finished.value = false }
  try {
    const data = typeId.value
      ? await api.spacesByType(typeId.value, current.value)
      : await api.spacesByName(kw.value || '', current.value)
    const list = ((data as Space[]) || []).map((s) => {
      s.images = firstImg(s.images)
      return s
    })
    spaces.value = spaces.value.concat(list)
    // 后端每页条数不同：of/type 用 DEFAULT_PAGE_SIZE=5，of/name 用 MAX_PAGE_SIZE=10
    const pageSize = typeId.value ? 5 : 10
    if (list.length < pageSize) finished.value = true
    else current.value += 1
  } catch (e: any) {
    ElMessage.error(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function pickType(t: any) {
  typeId.value = t ? t.id : null
  typeName.value = t ? t.name : '学习空间'
  applySort()
  querySpaces(true)
}
function doSearch() { typeId.value = null; applySort(); querySpaces(true) }
function setSort(s: string) { sort.value = s; applySort() }
function applySort() {
  if (sort.value === 'score') spaces.value.sort((a, b) => (b.score || 0) - (a.score || 0))
  else if (sort.value === 'sold') spaces.value.sort((a, b) => (b.sold || 0) - (a.sold || 0))
}
function toDetail(s: Space) { router.push({ path: '/space-detail', query: { id: String(s.id) } }) }
function goBack() { router.back() }
function onScroll(e: Event) {
  const el = e.target as HTMLElement
  if (el.scrollTop + el.offsetHeight + 30 > el.scrollHeight) querySpaces(false)
}

onMounted(() => {
  typeId.value = route.query.type ? Number(route.query.type) : null
  kw.value = (route.query.name as string) || ''
  typeName.value = kw.value && !typeId.value ? kw.value : '学习空间'
  queryTypes()
  querySpaces(true)
})
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="goBack" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">{{ typeName }}</div>
    </div></div>
    <div class="yx-content" style="padding: 0 14px">
      <div class="yx-chips">
        <span class="yx-chip" :class="{ on: !typeId }" @click="pickType(null)">全部</span>
        <span v-for="t in types" :key="t.id" class="yx-chip" :class="{ on: typeId === t.id }" @click="pickType(t)">{{ t.name }}</span>
      </div>
      <div style="display:flex;gap:10px;margin:10px 0">
        <input ref="kwInput" v-model="kw" placeholder="搜索空间名称" @keyup.enter="doSearch" style="flex:1;padding:8px;border:1px solid #ddd;border-radius:8px">
        <button @click="doSearch" style="padding:8px 14px;border:0;border-radius:8px;background:#0F766E;color:#fff">搜索</button>
      </div>
      <div style="display:flex;gap:10px;margin-bottom:10px;font-size:13px">
        <span @click="setSort('')" :style="{color: sort==='' ? '#0F766E' : '#666', cursor:'pointer'}">智能推荐</span>
        <span @click="setSort('score')" :style="{color: sort==='score' ? '#0F766E' : '#666', cursor:'pointer'}">评分优先</span>
        <span @click="setSort('sold')" :style="{color: sort==='sold' ? '#0F766E' : '#666', cursor:'pointer'}">人气优先</span>
      </div>
      <div @scroll="onScroll" style="max-height:70vh;overflow:auto">
        <div v-for="s in spaces" :key="s.id" class="yx-near" @click="toDetail(s)">
          <img v-if="s.images" class="yx-near__img" :src="s.images" alt="">
          <div v-else class="yx-near__img"></div>
          <div class="yx-near__body">
            <div class="yx-near__title">{{ s.name }}</div>
            <div class="yx-near__meta ellipsis">{{ s.area || s.address || '城市学习空间' }}</div>
            <div class="yx-near__meta">评分 {{ ((s.score || 0) / 10).toFixed(1) }} · 销量 {{ s.sold || 0 }} · ¥{{ s.avgPrice || 0 }}/时</div>
            <span style="display:inline-block;background:#ECFDF5;color:#0F6E56;border-radius:999px;padding:2px 8px;font-size:11px;margin-top:4px">可预约</span>
          </div>
        </div>
        <div v-if="loading" style="color:#888;text-align:center;padding:12px">加载中…</div>
        <div v-else-if="!spaces.length" style="color:#aaa;text-align:center;padding:16px">没有找到相关空间</div>
        <div v-else-if="finished" style="color:#aaa;text-align:center;padding:12px">没有更多了</div>
      </div>
    </div>
  </div>
</template>

