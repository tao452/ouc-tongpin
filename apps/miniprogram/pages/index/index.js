const app = getApp()

Page({
  data: {
    loginReady: false,
    loginSuccess: false,
    needStudentVerify: false,
    userId: ''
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

  // 跳转到学号认证页面
  goStudentVerify() {
    wx.navigateTo({
      url: '/pages/student-verify/index'
    })
  },

  // 跳转到个人资料页面
  goProfile() {
    wx.navigateTo({
      url: '/pages/profile/profile'
    })
  },

  // 进入搭子广场
  goPlaza() {
    wx.switchTab({
      url: '/pages/plaza/index'
    })
  }

})
