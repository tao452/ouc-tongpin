// 同频对话：会话列表容器。当前 V1.0 尚未实装消息收发（#16），
// 页面提供「搭子簿」入口与空态引导，避免把对话做成通用 IM。
Page({
  data: {
    loginReady: false,
    loginSuccess: false,
    // 会话列表数据待 #16 同频对话接口实装后接入，当前为空态演示。
    conversations: []
  },

  onShow() {
    const app = getApp()
    this.setData({
      loginReady: !!(app && app.globalData && app.globalData.loginReady),
      loginSuccess: !!(app && app.globalData && app.globalData.userInfo)
    })
  },

  // 进入搭子簿（活动分组 + 备注 + 再约，#107）
  goBuddyBook() {
    wx.showToast({
      title: '搭子簿将在匹配成功后开放',
      icon: 'none'
    })
  },

  // 去首页一键匹配，开启一段同频对话
  goMatch() {
    wx.switchTab({
      url: '/pages/index/index'
    })
  },

  // 去找搭子页搜索需求
  goPlaza() {
    wx.switchTab({
      url: '/pages/plaza/index'
    })
  }
})
