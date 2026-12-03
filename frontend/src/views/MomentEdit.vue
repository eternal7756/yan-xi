<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '@/api'

const router = useRouter()
const fileList = ref<string[]>([])
const form = ref({ title: '', content: '' })
const showDialog = ref(false)
const spaces = ref<any[]>([])
const spaceName = ref('')
const selectedSpace = ref<any>({})
const submitting = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

async function querySpaces() {
  try { spaces.value = (await api.spacesByName(spaceName.value || '')) || [] }
  catch (e: any) { ElMessage.error(e?.message || '加载失败') }
}
function selectSpace(s: any) { selectedSpace.value = s; showDialog.value = false }
function firstImg(images?: string) { return (images || '').split(',')[0] }

async function submit() {
  if (submitting.value) return
  if (!form.value.content && !form.value.title) { ElMessage.error('写点什么再发布吧'); return }
  const data: any = { ...form.value, images: fileList.value.join(',') }
  if (selectedSpace.value?.id) data.spaceId = selectedSpace.value.id
  submitting.value = true
  try {
    await api.publishMoment(data)
    ElMessage.success('发布成功')
    setTimeout(() => router.push('/profile'), 1000)
  } catch (e: any) {
    submitting.value = false
    ElMessage.error(e?.message || '发布失败')
  }
}

function openFileDialog() { fileInput.value?.click() }
async function fileSelected() {
  const file = fileInput.value?.files?.[0]
  if (!file) return
  const fd = new FormData()
  fd.append('file', file)
  try {
    const data: any = await api.uploadImage(fd)
    // 后端已返回完整路径 /imgs/blogs/...，不要再拼前缀
    fileList.value.push(typeof data === 'string' && data.startsWith('/imgs') ? data : '/imgs' + data)
  } catch (e: any) { ElMessage.error(e?.message || '上传失败') }
  if (fileInput.value) fileInput.value.value = ''  // 允许再次选同一文件
}
async function deletePic(i: number) {
  const name = fileList.value[i].replace('/imgs', '')
  try { await api.deleteImage(name) } catch { /* 忽略 */ }
  fileList.value.splice(i, 1)
}

onMounted(() => {
  if (!sessionStorage.getItem('token')) { router.replace({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } }); return }
  querySpaces()
})
</script>

<template>
  <div class="yx-app">
    <div class="yx-topbar"><div class="yx-topbar__inner">
      <span @click="router.back()" style="cursor:pointer">‹ 返回</span>
      <div class="yx-logo__name">发动态</div>
    </div></div>
    <div class="yx-content" style="padding: 16px">
      <div style="background:#fff;border-radius:12px;padding:16px">
        <input v-model="form.title" placeholder="标题（可选）" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px">
        <textarea v-model="form.content" placeholder="分享你的研席日常…" rows="5" style="width:100%;padding:12px;margin-bottom:12px;border:1px solid #ddd;border-radius:8px"></textarea>
        <div style="font-size:12px;color:#888;margin-bottom:6px">添加图片（可选）</div>
        <div style="display:flex;gap:8px;margin-bottom:12px">
          <img v-for="(p, i) in fileList" :key="i" :src="p" style="width:60px;height:60px;object-fit:cover;border-radius:8px" @click="deletePic(i)">
          <button @click="openFileDialog" style="width:60px;height:60px;border:1px dashed #ccc;border-radius:8px;background:#fff;color:#999">+</button>
          <input ref="fileInput" type="file" accept="image/*" style="display:none" @change="fileSelected">
        </div>
        <div @click="showDialog = true" style="padding:10px;border:1px solid #eee;border-radius:8px;font-size:13px;color:#0F766E;cursor:pointer">
          {{ selectedSpace?.name || '关联学习空间（可选）' }}
        </div>
        <button @click="submit" :disabled="submitting" style="width:100%;margin-top:16px;padding:12px;border:0;border-radius:8px;background:#0F766E;color:#fff">{{ submitting ? '发布中…' : '发布' }}</button>
      </div>

      <div v-if="showDialog" style="position:fixed;inset:0;background:#0006;display:flex;align-items:flex-end;z-index:100" @click.self="showDialog=false">
        <div style="width:100%;background:#fff;border-radius:16px 16px 0 0;padding:16px;max-height:70vh;overflow:auto">
          <div style="display:flex;gap:8px;margin-bottom:12px">
            <input v-model="spaceName" placeholder="搜索学习空间" @keyup.enter="querySpaces" style="flex:1;padding:10px;border:1px solid #ddd;border-radius:8px">
            <button @click="querySpaces" style="padding:0 14px;border:0;border-radius:8px;background:#0F766E;color:#fff">搜索</button>
          </div>
          <div v-for="s in spaces" :key="s.id" @click="selectSpace(s)" style="display:flex;align-items:center;gap:10px;padding:10px;border-bottom:1px solid #f0f0f0">
            <img :src="firstImg(s.images)" style="width:48px;height:48px;border-radius:8px;object-fit:cover">
            <div><div style="font-weight:700">{{ s.name }}</div><div style="color:#999;font-size:12px">{{ s.area || s.address }}</div></div>
          </div>
          <div v-if="!spaces.length" style="color:#999;text-align:center;padding:16px">无匹配空间</div>
        </div>
      </div>
    </div>
  </div>
</template>

