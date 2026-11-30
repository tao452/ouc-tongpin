const app = getApp()
const { request } = require('../../utils/request.js')

const SCENE_OPTIONS = ['不限', '自习', '运动', '学习', '美食', '娱乐']

Page({
  data: {
    loginReady: false,
    loginSuccess: false,
    needStudentVerify: false,
    userId: '',

    // 一键匹配（首页核心）：选偏好 -> 契合度列表 -> 看画像 -> 申请
    sceneOptions: SCENE_OPTIONS,
    sceneIndex: 0,
    scene: '',
    matching: false,
    matched: false,
    recommendations: [],
    // 画像弹层（看对方四栏画像）
    showProfile: false,
    activeProfile: null
  },

  onShow() {
    this.syncLoginState()
  },

  // 同步全局登录状态
  syncLoginState() {
    const globalData = app.globalData

    if (!globalData.loginReady && app.loginPromise) {
      app.loginPromise.then(() => {
        this.updateLoginState()
      })
      return
    }

    this.updateLoginState()
  },

  // 更新页面上的登录状态
  updateLoginState() {
    const globalData = app.globalData
    const userInfo = globalData.userInfo || {}

    this.setData({
      loginReady: globalData.loginReady,
      loginSuccess: !!globalData.token,
      needStudentVerify: !!userInfo.needStudentVerify,
      userId: userInfo.userId || ''
    })
  },

  // 选择活动偏好
  onSceneChange(e) {
    const index = Number(e.detail.value)
    this.setData({
      sceneIndex: index,
      scene: index === 0 ? '' : SCENE_OPTIONS[index]
    })
  },

  // 一键匹配：按画像契合度推人（不推需求帖）
  async doMatch() {
    if (this.data.matching) return
    if (!this.data.loginSuccess) {
      wx.showToast({ title: '请先登录', icon: 'none' })
      return
    }

    this.setData({ matching: true })

    try {
      const res = await request({
        url: '/api/match/recommendations',
        method: 'POST',
        data: {
          scene: this.data.scene || undefined,
          size: 10
        }
      })
      const list = (res && res.data) || []
      this.setData({ recommendations: list, matched: true })
      if (list.length === 0) {
        wx.showToast({ title: '还没有合适的搭子，稍后再试', icon: 'none' })
      }
    } catch (err) {
      console.error('一键匹配失败', err)
      wx.showToast({ title: '匹配失败，请稍后重试', icon: 'none' })
    } finally {
      this.setData({ matching: false })
    }
  },

  // 打开对方画像卡（推荐理由只用稳定画像维度）
  viewProfile(e) {
    const idx = Number(e.currentTarget.dataset.index)
    const item = this.data.recommendations[idx]
    if (item) this.setData({ showProfile: true, activeProfile: item })
  },

  closeProfile() {
    this.setData({ showProfile: false, activeProfile: null })
  },

  // 申请成为搭子（申请闭环 #108 实装前给出明确提示，不做假按钮）
  applyBuddy() {
    wx.showToast({ title: '申请功能即将开放', icon: 'none' })
  },

  // 跳转到学号认证页面
  goStudentVerify() {
    wx.navigateTo({
      url: '/pages/student-verify/index'
    })
  },

  // 进入搭子广场
  goPlaza() {
    wx.switchTab({
      url: '/pages/plaza/index'
    })
  }

})
