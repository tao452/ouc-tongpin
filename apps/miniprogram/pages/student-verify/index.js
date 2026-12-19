// 校内身份认证入口页：改为跳转 my.ouc.edu.cn 登录（CAS 回调），不再手填学号/截图。
const { request } = require('../../utils/request.js')

Page({
  data: {
    checking: false,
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
      this.setData({ verified: !!(data && data.verified) })
    } catch (err) {
      // 状态查询失败不影响发起认证
    }
  },

  // 去校内登录页认证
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
