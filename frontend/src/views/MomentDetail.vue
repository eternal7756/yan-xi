<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const route = useRoute()
const router = useRouter()
const blog = ref<any>({})
const space = ref<any>({})
const likes = ref<any[]>([])
const comments = ref<any[]>([])
const user = ref<any>({})
const followed = ref(false)
const idx = ref(0)
const commentText = ref('')
const id = computed(() => route.query.id as string)

function firstImg(images?: string) { return (images || '').split(',')[0] }
function fmtTime(t: any) {
  if (!t) return ''
  if (Array.isArray(t)) {
    const [y, m, d, h, mi] = t
    const p = (x: number) => String(x).padStart(2, '0')
    return `${y}-${p(m)}-${p(d)} ${p(h)}:${p(mi)}`
  }
  return t
}
function needLogin() { ElMessage.error('请先登录'); setTimeout(() => router.push({ path: '/login', query: { redirect: '/moment-detail?id=' + id.value } }), 300) }

async function queryBlog() {
  try {
    const data: any = await api.moment(id.value)
    data.images = (data.images || '').split(',').filter(Boolean)
    blog.value = data
    if (data.spaceId) querySpace(data.spaceId)
    queryLikes()
    // 等登录用户信息就绪后再判断关注态（queryUser 与 queryBlog 原本并发，直接读 user.id 可能为空）
    await queryUser()
    if (user.value.id && user.value.id !== data.userId) queryFollowState(data.userId)
  } catch (e: any) { ElMessage.error(e?.message || '加载失败') }
}
async function querySpace(sid: number) {
  try { space.value = (await api.spaceDetail(sid)) || {} } catch { /* 忽略 */ }
}
async function queryLikes() {
  try { likes.value = (await api.momentLikes(id.value)) || [] } catch { /* 忽略 */ }
}
async function queryUser() {
  // 游客也能看动态详情：api.me() 带 skipAuthRedirect，401 不强制跳登录
  try { user.value = (await api.me()) || {} } catch { user.value = {} }
}
async function queryComments() {
  if (!id.value) return
  try { comments.value = (await api.comments(id.value)) || [] } catch { /* 忽略 */ }
}
async function like() {
  if (!user.value.id) { needLogin(); return }
  try {
    await api.like(blog.value.id)
    blog.value.isLike = !blog.value.isLike
    blog.value.liked += blog.value.isLike ? 1 : -1
    queryLikes()
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}
async function queryFollowState(uid: number) {
  try { followed.value = Boolean(await api.followState(uid)) } catch { /* 忽略 */ }
}
async function follow() {
  if (!user.value.id) { needLogin(); return }
  try {
    await api.follow(blog.value.userId, !followed.value)
    followed.value = !followed.value
    ElMessage.success(followed.value ? '已关注' : '已取消关注')
  } catch (e: any) { ElMessage.error(e?.message || '操作失败') }
}
async function addComment() {
  if (!commentText.value.trim()) return
  if (!user.value.id) { needLogin(); return }
  try {
    await api.addComment({ momentId: blog.value.id, content: commentText.value.trim() })
    commentText.value = ''
    ElMessage.success('评论已发布')
    queryComments()
  } catch (e: any) { ElMessage.error(e?.message || '评论失败') }
}

function goUser() { if (blog.value.userId) router.push({ path: '/profile', query: { userId: String(blog.value.userId) } }) }
function toSpace() { if (space.value?.id) router.push({ path: '/space-detail', query: { id: String(space.value.id) } }) }
function share() { ElMessage.info('可复制链接分享给同学') }

onMounted(() => { queryBlog(); queryComments() })  // queryBlog 内部会 await queryUser
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">动态详情</div>
    </div></div>
    <div class="yx-content" style="padding: 14px">
      <div style="background:#fff;border-radius:12px;padding:14px;margin-bottom:12px">
        <div style="display:flex;align-items:center;gap:8px">
          <img :src="blog.icon || '/imgs/icons/default-avatar.svg'" @click.stop="goUser" style="width:34px;height:34px;border-radius:50%;object-fit:cover;cursor:pointer" alt="">
          <span style="font-size:13px" @click="goUser">{{ blog.name || '研席用户' }}</span>
          <button v-if="user.id && user.id !== blog.userId" @click="follow"
                  style="margin-left:auto;padding:4px 10px;border:1px solid #0F766E;border-radius:12px;background:#fff;color:#0F766E;font-size:11px">
            {{ followed ? '已关注' : '关注' }}
          </button>
        </div>
        <h3 style="font-size:16px;margin:12px 0">{{ blog.title }}</h3>
        <div style="font-size:14px;line-height:1.7">{{ blog.content }}</div>
        <div v-if="blog.images && blog.images.length">
          <img :src="blog.images[idx]" style="width:100%;border-radius:8px;margin-top:8px">
          <div v-if="blog.images.length > 1" style="display:flex;gap:6px;margin-top:6px;overflow:auto">
            <img v-for="(im, i) in blog.images" :key="i" :src="im" @click="idx = i"
                 :style="{width:'56px',height:'56px',objectFit:'cover',borderRadius:'6px',cursor:'pointer',border: i===idx ? '2px solid #0F766E' : 'none'}">
          </div>
        </div>
        <div style="color:#aaa;font-size:11px;margin-top:10px">{{ fmtTime(blog.createTime) }}</div>
        <div style="display:flex;gap:14px;margin-top:12px;font-size:13px">
          <span @click="like" :style="{color: blog.isLike ? '#e33' : '#666', cursor:'pointer'}">♥ {{ blog.liked || 0 }}</span>
          <span @click="share" style="margin-left:auto;color:#888;cursor:pointer">分享</span>
        </div>
        <div v-if="space.id" @click="toSpace" style="display:flex;align-items:center;gap:8px;background:#F7F8FA;border-radius:10px;padding:8px;margin-top:10px;cursor:pointer">
          <img :src="firstImg(space.images)" style="width:44px;height:44px;object-fit:cover;border-radius:8px">
          <div style="flex:1;min-width:0">
            <div style="font-weight:700;font-size:13px">{{ space.name }}</div>
            <div style="color:#888;font-size:12px">★ {{ ((space.score || 0) / 10).toFixed(1) }} · {{ space.area || space.address }}</div>
          </div>
          <span style="color:#999">›</span>
        </div>
      </div>
      <div style="background:#fff;border-radius:12px;padding:14px;margin-bottom:12px">
        <div style="font-size:14px;font-weight:600;margin-bottom:10px">{{ blog.liked || 0 }} 人点赞</div>
        <div style="display:flex;gap:6px;flex-wrap:wrap">
          <img v-for="u in likes" :key="u.id" :src="u.icon || '/imgs/icons/default-avatar.svg'" :title="u.nickName"
               style="width:28px;height:28px;border-radius:50%;object-fit:cover">
          <span v-if="!likes.length" style="color:#888;font-size:12px">还没有人点赞，抢沙发~</span>
        </div>
      </div>
      <div style="background:#fff;border-radius:12px;padding:14px">
        <div style="font-size:14px;font-weight:600;margin-bottom:10px">评论 {{ comments.length }}</div>
        <div v-for="c in comments" :key="c.id" style="display:flex;gap:8px;border-bottom:1px solid #f0f0f0;padding:8px 0;font-size:13px">
          <img :src="c.icon || '/imgs/icons/default-avatar.svg'" style="width:28px;height:28px;border-radius:50%;object-fit:cover;flex:none">
          <div style="flex:1">
            <div style="font-weight:700">{{ c.name || '用户' }}</div>
            <div style="color:#666">{{ c.content }}</div>
            <div style="color:#aaa;font-size:11px;margin-top:4px">{{ fmtTime(c.createTime) }}</div>
          </div>
        </div>
        <div v-if="comments.length===0" style="color:#aaa;font-size:13px">暂无评论</div>
        <div style="display:flex;gap:8px;margin-top:12px">
          <input v-model="commentText" placeholder="说点什么…" style="flex:1;padding:10px;border:1px solid #ddd;border-radius:8px">
          <button @click="addComment" style="padding:0 14px;border:0;border-radius:8px;background:#0F766E;color:#fff">发送</button>
        </div>
      </div>
    </div>
  </div>
</template>

