const {
  canInteract,
  api,
  screen,
  profileView,
  reportObject,
} = require('../../utils/companion');

screen({
  data: {
    profile: null,
    error: '',
    saving: false,
  },

  onLoad(options) {
    this.id = Number(options.id);
  },

  async onShow() {
    try {
      const profile = await api(
        '/api/companion/profiles/' + this.id
      );

      this.setData({
        profile: profileView(profile),
        error: '',
      });

    } catch (error) {
      this.showError(error);
    }
  },

  // 举报临时状态
  report() {
    return reportObject('STATUS', this.id);
  },

  // 错误提示
  showError(error) {
    const message =
      (error.data && error.data.message) ||
      error.message ||
      '操作失败，请稍后重试';

    this.setData({ error: message });

    wx.showToast({
      title: message,
      icon: 'none',
    });
  },

  // 打开公共申请弹窗
  apply(e) {
    if (!canInteract('申请搭子')) return;
    const source =
      e.currentTarget.dataset.source || 'PROFILE';

    const sheet = this.selectComponent('#applicationSheet');

    if (!sheet || !this.data.profile) return;

    sheet.open({
      source,
      targetUserId: this.id,
      targetName: this.data.profile.nickname,
      sourceLabel: source === 'STATUS'
        ? '临时状态'
        : '同学画像',
      context: source === 'STATUS'
        ? '你好，想和你一起参加这个活动！'
        : '你好，想和你一起做搭子！',
    });
  },
});
