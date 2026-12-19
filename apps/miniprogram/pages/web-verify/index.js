// 校内身份认证：web-view 打开 my.ouc.edu.cn 登录页。
// 用户在 ouc 页面登录成功后，由后端回调置 auth.verified；本页 onShow 轮询结果。
const { request } = require('../../utils/request.js')

Page({
  data: {
    verifyUrl: '',
    ready: false,
    error: ''
  },

  async onLoad() {
    await this.start()
  },

  async start() {
    this.setData({ ready: false, error: '' })
    try {
      const data = await request({
        url: '/api/auth/verify/url',
        method: 'GET',
        showLoading: false
      })
      if (!data || !data.verifyUrl) {
        throw new Error('未获取到登录地址')
      }
      this.setData({ verifyUrl: data.verifyUrl, ready: true })
    } catch (err) {
      this.setData({ error: err.message || '发起认证失败，请重试' })
    }
  },

  // web-view 加载失败时给出重试入口
  onWebError() {
    this.setData({ error: '校内登录页加载失败，请检查网络后重试' })
  },

  retry() {
    this.start()
  },

  // 用户在 ouc 页面完成登录后点此按钮（或回调页提示返回）主动查询认证结果。
  async checkResult() {
    wx.showLoading({ title: '校验中...', mask: true })
    try {
      const data = await request({
        url: '/api/auth/verify/status',
        method: 'GET',
        showLoading: false
      })
      wx.hideLoading()
      if (data && data.verified) {
        const app = getApp()
        if (app.globalData.userInfo) {
          app.globalData.userInfo.needStudentVerify = false
        }
        wx.showModal({
          title: '认证成功',
          content: '校内账号登录成功，身份认证已完成。',
          showCancel: false,
          success: () => wx.navigateBack()
        })
      } else {
        wx.showModal({
          title: '尚未完成认证',
          content: '请先在打开的页面里完成校内账号登录，再点"查询认证结果"。',
          showCancel: false
        })
      }
    } catch (err) {
      wx.hideLoading()
      wx.showToast({ title: err.message || '查询失败', icon: 'none' })
    }
  }
})
