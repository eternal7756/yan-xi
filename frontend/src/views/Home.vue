<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'
import FootBar from '@/components/FootBar.vue'

const router = useRouter()
const types = ref<any[]>([])
const spaces = ref<any[]>([])
const moments = ref<any[]>([])
const nearby = ref<any[]>([])
const kw = ref('')
const nearbyType = ref(0)
const feedTab = ref<'hot' | 'follow'>('hot')
const myX = ref<number | null>(null)
const myY = ref<number | null>(null)
const locText = ref('定位中…')
const kwInput = ref<HTMLInputElement | null>(null)

function firstImg(images?: string) { return (images || '').split(',')[0] }
function firstN(images: string, n: number) { return (images || '').split(',').slice(0, n) }
function fmtDist(d: any) {
  if (d == null) return ''
  const km = Number(d)
  if (Number.isNaN(km)) return ''
  return km < 1 ? Math.round(km * 1000) + ' m' : km.toFixed(1) + ' km'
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

async function queryTypes() {
  try { types.value = (await api.spaceTypes()) || [] } catch { /* 忽略 */ }
}
async function querySpaces() {
  try { spaces.value = ((await api.spacesByName('')) || []).slice(0, 4) } catch { /* 忽略 */ }
}
async function queryHotBlogs() {
  try { moments.value = (await api.hotMoments()) || [] } catch { /* 忽略 */ }
}
async function queryFollowBlogs() {
  try {
    // 关注流返回 ScrollResult{list,minTime,offset}（滚动分页结构），不是裸数组
    const res: any = await api.followMoments(undefined, 0)
    moments.value = res?.list || []
  } catch { moments.value = []; ElMessage.error('关注动态需要先登录') }
}

// 固定杭州西湖坐标：演示数据都在杭州，真实定位不在杭州时 5km 内查不到空间
function setLoc(x: number, y: number, text: string) {
  myX.value = x; myY.value = y; locText.value = text
  queryNearby()
}
async function queryNearby() {
  if (myX.value == null || myY.value == null) return
  try {
    nearby.value = (await api.nearby(myX.value, myY.value, nearbyType.value)) || []
  } catch { nearby.value = [] }
}
function pickNearType(id: number) { nearbyType.value = id; queryNearby() }

function switchFeed(tab: 'hot' | 'follow') {
  if (feedTab.value === tab) return
  feedTab.value = tab
  moments.value = []
  if (tab === 'hot') queryHotBlogs()
  else queryFollowBlogs()
}

function focusKw() { kwInput.value?.focus() }
function goSearch() { router.push({ path: '/space-list', query: { name: kw.value || '' } }) }
function goMe() { router.push('/profile') }
function goMoment() { router.push('/moment-edit') }
function toList(t?: any) {
  if (t) router.push({ path: '/space-list', query: { type: String(t.id), name: t.name } })
  else router.push('/space-list')
}
function toSpace(s: any) { router.push({ path: '/space-detail', query: { id: String(s.id) } }) }
function toSpaceId(id: number) { router.push({ path: '/space-detail', query: { id: String(id) } }) }
function toMoment(b: any) { router.push({ path: '/moment-detail', query: { id: String(b.id) } }) }
function goUser(b: any) { if (b.userId) router.push({ path: '/profile', query: { userId: String(b.userId) } }) }
function preview(img: string) { window.open(img, '_blank') }
async function like(b: any) {
  if (!sessionStorage.getItem('token')) {
    ElMessage.error('请先登录')
    setTimeout(() => router.push({ path: '/login', query: { redirect: '/' } }), 300)
    return
  }
  try {
    await api.like(b.id)
    b.isLike = !b.isLike
    b.liked = b.isLike ? b.liked + 1 : b.liked - 1
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}

onMounted(() => {
  queryTypes()
  querySpaces()
  queryHotBlogs()
  setLoc(120.149192, 30.316078, '默认位置·杭州西湖')
})
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <div class="yx-logo">
        <div class="yx-logo__mark"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2"><path d="M4 5 L12 9 L20 5 L20 19 L12 23 L4 19 Z"/></svg></div>
        <div class="yx-logo__name">研席</div>
      </div>
      <div class="yx-search" @click="focusKw">
        <span style="color:#888">🔍</span>
        <input ref="kwInput" v-model="kw" placeholder="搜索自习室 / 图书馆 / 学习空间" @keyup.enter="goSearch" style="border:0;background:transparent;outline:none;flex:1">
      </div>
      <div @click="goMe" style="cursor:pointer">☺</div>
    </div></div>

    <div class="yx-hero">
      <h3>研席 · 共享学习空间</h3>
      <p>专注每一段深度学习时光，预约身边的安静角落</p>
    </div>

    <div class="yx-cats">
      <div v-for="t in types" :key="t.id" class="yx-cat" @click="toList(t)">
        <div class="yx-cat__ic"><img v-if="t.icon" :src="t.icon" style="width:26px;height:26px;border-radius:8px"><span v-else>📚</span></div>
        <span>{{ t.name }}</span>
      </div>
    </div>

    <div class="yx-section">
      <div class="yx-h2"><span>附近好座</span><span class="more">{{ locText }}</span></div>
      <div class="yx-chips">
        <span class="yx-chip" :class="{on: nearbyType === 0}" @click="pickNearType(0)">全部</span>
        <span v-for="t in types" :key="t.id" class="yx-chip" :class="{on: nearbyType === t.id}" @click="pickNearType(t.id)">{{ t.name }}</span>
      </div>
      <div v-for="s in nearby" :key="s.id" class="yx-near" @click="toSpace(s)">
        <img v-if="s.images" class="yx-near__img" :src="firstImg(s.images)" alt="">
        <div v-else class="yx-near__img"></div>
        <div class="yx-near__body">
          <div class="yx-near__title">{{ s.name }}</div>
          <div class="yx-near__meta ellipsis">{{ s.area || s.address || '城市学习空间' }}</div>
        </div>
        <div v-if="s.distance != null" class="yx-near__dist">{{ fmtDist(s.distance) }}</div>
      </div>
      <div v-if="!nearby.length" class="yx-empty">📍 {{ locText === '定位中…' ? '正在获取位置…' : '附近暂无可预约空间' }}</div>
    </div>

    <div class="yx-section" style="padding-top:0">
      <div class="yx-h2"><span>为你推荐的学习空间</span><span class="more" @click="toList()">全部 ›</span></div>
      <div v-for="s in spaces" :key="s.id" class="yx-near" @click="toSpace(s)">
        <img v-if="s.images" class="yx-near__img" :src="firstImg(s.images)" alt="">
        <div v-else class="yx-near__img"></div>
        <div class="yx-near__body">
          <div class="yx-near__title">{{ s.name }}</div>
          <div class="yx-near__meta ellipsis">{{ s.area || s.address || '城市学习空间' }}</div>
          <div class="yx-near__meta">★ {{ ((s.score || 0) / 10).toFixed(1) }} · {{ s.sold ? s.sold + ' 人学习过' : '新空间' }}</div>
        </div>
      </div>
      <div v-if="!spaces.length" class="yx-empty">🏠 暂无推荐空间</div>
    </div>

    <div class="yx-section" style="padding-top:0">
      <div class="yx-h2"><span>学习动态</span><span class="more" @click="goMoment">去发布 ›</span></div>
      <div class="yx-feed-tabs">
        <div class="yx-feed-tab" :class="{on: feedTab === 'hot'}" @click="switchFeed('hot')">推荐</div>
        <div class="yx-feed-tab" :class="{on: feedTab === 'follow'}" @click="switchFeed('follow')">关注</div>
      </div>
      <div v-for="b in moments" :key="b.id" class="yx-post" @click="toMoment(b)">
        <div class="yx-post__head">
          <img class="yx-avatar" :src="b.icon || '/imgs/icons/default-avatar.svg'" @click.stop="goUser(b)" alt="">
          <div><div class="yx-post__name">{{ b.name }}</div><div class="yx-post__time">{{ fmtTime(b.createTime) }}</div></div>
        </div>
        <div v-if="b.title" class="yx-post__title">{{ b.title }}</div>
        <div class="yx-post__text">{{ b.content }}</div>
        <div v-if="b.images" class="yx-post__imgs">
          <img v-for="(img, i) in firstN(b.images, 3)" :key="i" :src="img" @click.stop="preview(img)">
        </div>
        <div class="yx-post__foot">
          <div class="lk" :class="{on: b.isLike}" @click.stop="like(b)">♥ {{ b.liked }}</div>
          <div>💬 {{ b.comments || 0 }}</div>
          <div v-if="b.spaceId" @click.stop="toSpaceId(b.spaceId)">📍 关联空间</div>
        </div>
      </div>
      <div v-if="!moments.length" class="yx-empty">
        {{ feedTab === 'hot' ? '✍️ 还没有动态，去发布第一条学习记录吧' : '👥 关注的人还没有发动态，或请先登录' }}
      </div>
    </div>

    <FootBar :active="1" />
  </div>
</template>

