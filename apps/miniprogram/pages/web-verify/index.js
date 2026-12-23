// 校内身份认证：本地演示版。
// 真实环境应由 web-view 打开学校统一身份认证登录页，登录成功后由学校回调后端校验票据。
// 本演示环境无法直连学校认证端点，改为本地模拟登录动作，但仍完整走后端的
// /verify/url -> /verify/callback -> /verify/status 回调链路（后端 mock 模式跳过票据校验）。
const { request } = require('../../utils/request.js')

Page({
  data: {
    loading: true,
    state: '',
    studentId: '',
    error: '',
    submitting: false
  },

  async onLoad() {
    await this.start()
  },

  // 发起认证：后端生成一次性 state 并返回（演示环境同时返回一个模拟登录地址，仅展示用）。
  async start() {
    this.setData({ loading: true, error: '', submitting: false })
    try {
      const data = await request({
        url: '/api/auth/verify/url',
        method: 'GET',
        showLoading: false
      })
      if (!data || !data.state) {
        throw new Error('未获取到认证会话，请重试')
      }
      this.setData({ state: data.state, loading: false })
    } catch (err) {
      this.setData({ error: err.message || '发起认证失败，请重试', loading: false })
    }
  },

  onStudentIdInput(e) {
    this.setData({ studentId: e.detail.value })
  },

  // 模拟"校内登录成功"：调用真实回调链路，后端在 mock 模式下据此置 auth.verified=true。
  async mockLogin() {
    if (this.data.submitting || !this.data.state) return
    this.setData({ submitting: true })
    try {
      await request({
        url: '/api/auth/verify/callback',
        method: 'GET',
        data: { state: this.data.state, ticket: 'demo-ticket', outcome: 'success' },
        showLoading: false
      })
      // 回调成功后查询认证状态
      const data = await request({
        url: '/api/auth/verify/status',
        method: 'GET',
        showLoading: false
      })
      if (data && data.verified) {
        const app = getApp()
        if (app.globalData.userInfo) {
          app.globalData.userInfo.needStudentVerify = false
        }
        wx.showModal({
          title: '认证成功',
          content: '校内账号登录成功，身份认证已完成（演示模式）。',
          showCancel: false,
          success: () => wx.navigateBack()
        })
      } else {
        wx.showToast({ title: '认证状态未更新，请重试', icon: 'none' })
        this.setData({ submitting: false })
      }
    } catch (err) {
      this.setData({ submitting: false })
      wx.showToast({ title: err.message || '模拟登录失败，请重试', icon: 'none' })
    }
  },

  retry() {
    this.start()
  }
})
