const { canInteract, api, screen, profileView, reportObject, requireVerify } = require('../../utils/companion');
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
      const profile = await api('/api/companion/profiles/' + this.id);

      this.setData({
        profile: profileView(profile),
        error: '',
      });
    } catch (error) {
      this.showError(error);
    }
  },

  report() {
    return reportObject('STATUS', this.id);
  },

  showError(error) {
    const message =
      (error.data && error.data.message) ||
      error.message ||
      '操作失败，请稍后重试';

    this.setData({ error: message });
    wx.showToast({ title: message, icon: 'none' });
  },

  async apply(e) {
    if (!canInteract('申请搭子')) return;
    if (this.data.saving) return;

    const source = e.currentTarget.dataset.source || 'PROFILE';

    this.setData({ saving: true, error: '' });

    try {
      await api('/api/match/applications', 'POST', {
        source,
        targetUserId: this.id,
        context:
          source === 'STATUS'
            ? '回应你的状态，想和你一起做搭子'
            : '你好，想和你一起做搭子',
      });

      wx.showToast({ title: '申请已发送', icon: 'success' });
    } catch (error) {
      // 403 认证拦截由弹窗引导跳转；其余错误用本页统一提示。
      if (!requireVerify(error)) this.showError(error);
    } finally {
      this.setData({ saving: false });
    }
  },
});
