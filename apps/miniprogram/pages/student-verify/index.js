const config = require('../../config')
const { request } = require('../../utils/request.js')

Page({
  data: {
    checking: false,
    localDemo: !!config.localDemo,
    verified: false
  },

  onShow() {
    this.refreshStatus()
  },

  async refreshStatus() {
    try {
      const data = await request({
        url: '/api/auth/verify/status',
        method: 'GET',
        showLoading: false
      })
      const verified = !!(data && data.verified)
      const user = getApp().globalData.userInfo
      if (user) user.needStudentVerify = !verified
      this.setData({ verified })
    } catch (err) {
      // 状态查询失败不影响发起认证
    }
  },

  // 去校内登录页认证
  skip() {
    wx.navigateBack()
  },
  goVerify() {
    if (this.data.verified) {
      wx.showToast({ title: '已完成认证', icon: 'none' })
      return
    }
    wx.navigateTo({ url: '/pages/web-verify/index' })
  },

  // 已完成认证时重新查询一次
  async recheck() {
    if (this.data.checking) return
    this.setData({ checking: true })
    await this.refreshStatus()
    this.setData({ checking: false })
    if (this.data.verified) {
      wx.showToast({ title: '已认证', icon: 'success' })
    } else {
      wx.showToast({ title: '尚未完成认证', icon: 'none' })
    }
  }
})
