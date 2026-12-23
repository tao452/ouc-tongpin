const config = require('../../config');
const { screen } = require('../../utils/companion');

screen({
  data: {
    accounts: [],
    currentCode: '',
  },
  onLoad() {
    const currentCode = wx.getStorageSync('localDemoAccount') || 'local-buddy-a';
    this.setData({
      currentCode,
      accounts: config.demoAccounts.map((item) => ({
        ...item,
        initial: item.name[0],
        current: item.code === currentCode,
      })),
    });
  },
  choose(e) {
    const code = e.currentTarget.dataset.code;
    if (code === this.data.currentCode) {
      wx.showToast({ title: '当前已是这位同学', icon: 'none' });
      return;
    }
    return this.switchTo(code);
  },
  custom() {
    return wx.showModal({
      title: '自定义体验账号',
      editable: true,
      placeholderText: '输入账号 code，如 local-buddy-x',
      success: (result) => {
        if (!result.confirm) return;
        const code = String(result.content || '').trim();
        if (!code || code.length > 64) {
          wx.showToast({ title: '请输入 1-64 位账号 code', icon: 'none' });
          return;
        }
        return this.switchTo(code);
      },
    });
  },
  async switchTo(code) {
    wx.setStorageSync('localDemoAccount', code);
    const app = getApp();
    app.loginPromise = app.login();
    const result = await app.loginPromise;
    if (!result) {
      wx.showToast({ title: '登录失败，请检查后端服务', icon: 'none' });
      return;
    }
    wx.reLaunch({ url: '/pages/index/index' });
  },
});
