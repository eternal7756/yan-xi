import axios from 'axios'

const request = axios.create({
  baseURL: '/api',
  timeout: 5000,
})

// 请求拦截：从 sessionStorage 取 token 放到 header（统一 token 注入与响应拆壳）
request.interceptors.request.use((config) => {
  const token = sessionStorage.getItem('token')
  if (token) config.headers.authorization = token
  return config
})

// 401 去重锁：防止多个并发请求同时 401 导致重复跳转
let redirecting = false
function goLogin() {
  if (redirecting) return
  redirecting = true
  const current = window.location.pathname + window.location.search
  // 登录页自己不再跳（避免死循环）
  if (current.startsWith('/login')) { redirecting = false; return }
  window.location.replace('/login?redirect=' + encodeURIComponent(current))
}

request.interceptors.response.use(
  (resp) => {
    const data = resp.data
    if (data && typeof data === 'object' && 'success' in data) {
      if (data.success) return { ...resp, data: data.data }
      return Promise.reject(new Error(data.errorMsg || '请求失败'))
    }
    return resp
  },
  (err) => {
    if (err?.response?.status === 401) {
      // 页面主动声明 skip（如"我的"页探测登录态），交给页面自己处理，不强制跳
      if (err.config?.skipAuthRedirect) return Promise.reject(new Error('请先登录'))
      setTimeout(goLogin, 200)
      return Promise.reject(new Error('请先登录'))
    }
    return Promise.reject(err)
  },
)

// 统一解包：兼容 request.get(url, {x,y}) 与 request.get(url, {params:{x,y}}) 两种写法。
// 历史 api 用的是包装形式，不拆会发出 ?params[x]= 导致后端 @RequestParam 收不到。
function unwrapParams(params: any): any {
  if (params && typeof params === 'object' && 'params' in params && Object.keys(params).length === 1) {
    return params.params
  }
  return params
}

// 对外统一方法：返回 Promise<T>（已拆壳的业务数据）
async function get<T = any>(url: string, params?: any, skipAuthRedirect = false): Promise<T> {
  const resp = await request.get(url, { params: unwrapParams(params), skipAuthRedirect } as any)
  return resp.data as T
}
async function post<T = any>(url: string, body?: any, params?: any): Promise<T> {
  const resp = await request.post(url, body, { params: unwrapParams(params) })
  return resp.data as T
}
async function put<T = any>(url: string, body?: any): Promise<T> {
  const resp = await request.put(url, body)
  return resp.data as T
}

export default { get, post, put }
