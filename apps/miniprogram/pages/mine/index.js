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
    wx.showModal({
      title: '校内认证状态',
      content: this.data.localDemo
        ? '当前使用本地合成体验账号，认证标志来自测试数据。正式校内认证仍需学校核验。'
        : this.data.profile.verified
          ? '当前账号已完成校内身份认证。'
          : '请联系校园运营人员完成身份核验。',
      showCancel: false,
    });
  },
  async retry() {
    const app = getApp();
    app.loginPromise = app.login();
    await app.loginPromise;
    await this.reload();
  },
  switchAccount() {
    wx.showActionSheet({
      itemList: ['海大同学 · A', '林同学 · B', '陈同学 · C'],
      success: async (r) => {
        wx.setStorageSync(
          'localDemoAccount',
          ['local-buddy-a', 'local-buddy-b', 'local-buddy-c'][r.tapIndex]
        );
        const app = getApp();
        app.loginPromise = app.login();
        await app.loginPromise;
        wx.reLaunch({ url: '/pages/mine/index' });
      },
    });
  },
});
