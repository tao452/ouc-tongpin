const { api, screen, profileView } = require('../../utils/companion');
const config = require('../../config');
screen({
  data: {
    profile: null,
    error: '',
    counts: { applications: 0, matches: 0 },
    localDemo: !!config.localDemo,
  },
  async onShow() {
    await this.reload();
  },
  async reload() {
    const [me, apps, conversations] = await Promise.all([
      api('/api/companion/me'),
      api('/api/match/applications?role=INBOUND'),
      api('/api/companion/conversations'),
    ]);
    this.setData({
      profile: profileView(me),
      counts: {
        applications: apps.filter((a) => a.status === 'PENDING').length,
        matches: conversations.length,
      },
      error: '',
    });
  },
  edit() {
    wx.navigateTo({ url: '/pages/profile/profile' });
  },
  status() {
    wx.navigateTo({ url: '/pages/status/index' });
  },
  applications() {
    wx.navigateTo({ url: '/pages/applications/index' });
  },
  records() {
    wx.switchTab({ url: '/pages/message/index' });
  },
  credit() {
    wx.navigateTo({ url: '/pages/credit/index' });
  },
  verification() {
    if (!this.data.profile || !this.data.profile.verified) {
      wx.navigateTo({ url: '/pages/student-verify/index' });
      return;
    }
    wx.showModal({
      title: '校内认证状态',
      content: '已完成校内身份验证。',
      showCancel: false,
    });
  },
  async retry() {
    // 只重新拉数据，不重新登录：mock 模式下每次 wx.login 都会生成新账号。
    await this.reload();
  },
  switchAccount() {
    wx.navigateTo({ url: '/pages/demo-accounts/index' });
  },
});
