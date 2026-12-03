import request from './request'

export const api = {
  nearby: (x: number, y: number, typeId?: number) =>
    request.get('/space/nearby', { params: { x, y, typeId } }),
  spaceDetail: (id: number | string) => request.get(`/space/${id}`),
  slotsOfSpace: (spaceId: number | string) => request.get(`/slot/list/${spaceId}`),
  reserve: (slotId: number | string) => request.post(`/booking/reserve/${slotId}`),
  myBookings: () => request.get('/booking/list'),
  pay: (orderId: string) => request.post(`/booking/pay/${orderId}`),
  sign: () => request.post('/user/checkin'),
  signCount: () => request.get('/user/checkin/count'),
  me: () => request.get('/user/me', undefined, true),  // skipAuthRedirect：未登录时页面自己展示引导，游客探测登录态也用它

  logout: () => request.post('/user/logout'),
  // 空间列表 / 类型
  spaceTypes: () => request.get('/space-type/list'),
  spacesByType: (typeId: number, current: number) =>
    request.get('/space/of/type', { params: { typeId, current } }),
  spacesByName: (name: string, current: number = 1) =>
    request.get('/space/of/name', { params: { name, current } }),
  spaceHot: (id: number | string) => request.get(`/space/hot/${id}`),
  // 预约
  verify: (code: string) => request.post('/booking/verify', null, { params: { code } }),
  // 用户 / 资料
  login: (payload: { phone: string; code?: string; password?: string }) =>
    request.post('/user/login', payload),
  sendCode: (phone: string) => request.post('/user/code', null, { params: { phone } }),
  userInfo: (id: number | string) => request.get(`/user/info/${id}`),
  saveUserBase: (data: any) => request.put('/user/info', data),
  saveUserDetail: (data: any) => request.put('/user/info/detail', data),
  momentsOfMe: () => request.get('/moment/of/me'),
  followState: (uid: number | string) => request.get(`/follow/or/not/${uid}`),
  follow: (uid: number | string, yes: boolean) => request.put(`/follow/${uid}/${yes}`),
  // 密码
  changePassword: (data: any) => request.post('/user/password', data),
  resetPassword: (data: any) => request.post('/user/password/reset', data),
  // 动态
  moment: (id: number | string) => request.get(`/moment/${id}`),
  momentLikes: (id: number | string) => request.get(`/moment/likes/${id}`),
  like: (id: number | string) => request.put(`/moment/like/${id}`),
  comments: (momentId: number | string) => request.get(`/blog-comments/list/${momentId}`),
  addComment: (data: any) => request.post('/blog-comments', data),
  publishMoment: (data: any) => request.post('/moment', data),
  uploadImage: (fd: FormData) => request.post('/upload/blog', fd),
  deleteImage: (name: string) => request.get('/upload/blog/delete', { params: { name } }),
  // 首页动态
  hotMoments: () => request.get('/moment/hot'),
  followMoments: (lastId?: number, offset?: number) =>
    request.get('/moment/of/follow', { params: { lastId, offset } }),
  // 空间类型筛选（首页分类 tab）
  spacesOfType: (typeId: number) => request.get('/space/of/type', { params: { typeId } }),
}
