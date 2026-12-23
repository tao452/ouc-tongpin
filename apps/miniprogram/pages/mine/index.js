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
    const user = getApp().globalData.userInfo;
    if (user && String(user.userId) === String(me.userId)) user.needStudentVerify = !me.verified;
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
  openLogin() {
    if (this.openingVerify) return;
    this.openingVerify = true;
    const url = '/pages/web-verify/index';
    wx.navigateTo({
      url,
      fail: () => wx.reLaunch({
        url,
        fail: () => wx.showToast({ title: '认证页打开失败，请重试', icon: 'none' }),
      }),
      complete: () => { this.openingVerify = false; },
    });
  },
  verification() {
    if (!this.data.profile.verified) {
      this.openLogin();
      return;
    }
    wx.showModal({
      title: '校内认证状态',
      content: this.data.localDemo
        ? '当前为本地体验账号，认证状态仅在本地生效。'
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
      itemList: ['海大同学 · A', '林同学 · B', '陈同学 · C', '新同学 · 未认证体验'],
      success: async (r) => {
        wx.setStorageSync(
          'localDemoAccount',
          ['local-buddy-a', 'local-buddy-b', 'local-buddy-c', 'local-privacy-guest'][r.tapIndex]
        );
        const app = getApp();
        app.loginPromise = app.login();
        await app.loginPromise;
        wx.reLaunch({ url: '/pages/mine/index' });
      },
    });
  },
});
