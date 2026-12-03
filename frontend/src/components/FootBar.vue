<script setup lang="ts">
import { useRouter } from 'vue-router'
defineProps<{ active: number }>()
const router = useRouter()

function go(i: number) {
  const paths: Record<number, string> = { 0: '/moment-edit', 1: '/', 2: '/space-list', 4: '/profile' }
  if (paths[i]) router.push(paths[i])
}
</script>

<template>
  <div class="yx-tabbar">
    <div class="yx-tab" :class="{ active: active === 1 }" @click="go(1)"><span class="ico">⌂</span><div>首页</div></div>
    <div class="yx-tab" :class="{ active: active === 2 }" @click="go(2)"><span class="ico">⌕</span><div>找空间</div></div>
    <div class="yx-tab__add"><button @click="go(0)">＋</button></div>
    <div class="yx-tab" :class="{ active: active === 4 }" @click="go(4)"><span class="ico">☺</span><div>我的</div></div>
  </div>
</template>
<style scoped>
.yx-tab .ico { font-size: 20px; line-height: 1; }
</style>
