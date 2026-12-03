import { createRouter, createWebHistory } from 'vue-router'
import Home from '@/views/Home.vue'
import SpaceList from '@/views/SpaceList.vue'
import SpaceDetail from '@/views/SpaceDetail.vue'
import BookingList from '@/views/BookingList.vue'
import Login from '@/views/Login.vue'
import Profile from '@/views/Profile.vue'
import ProfileEdit from '@/views/ProfileEdit.vue'
import Password from '@/views/Password.vue'
import PasswordReset from '@/views/PasswordReset.vue'
import MomentDetail from '@/views/MomentDetail.vue'
import MomentEdit from '@/views/MomentEdit.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'home', component: Home },
    { path: '/space-list', name: 'spaceList', component: SpaceList },
    { path: '/space-detail', name: 'spaceDetail', component: SpaceDetail },
    { path: '/booking-list', name: 'bookingList', component: BookingList },
    { path: '/login', name: 'login', component: Login },
    { path: '/profile', name: 'profile', component: Profile },
    { path: '/profile-edit', name: 'profileEdit', component: ProfileEdit },
    { path: '/password', name: 'password', component: Password },
    { path: '/password-reset', name: 'passwordReset', component: PasswordReset },
    { path: '/moment-detail', name: 'momentDetail', component: MomentDetail },
    { path: '/moment-edit', name: 'momentEdit', component: MomentEdit },
  ],
})

export default router
