const { api, screen, profileView, reportObject } = require('../../utils/companion');
screen({
  data: { profile: null, error: '', saving: false },
  onLoad(options) {
    this.id = Number(options.id);
  },
  async onShow() {
    this.setData({
      profile: profileView(await api('/api/companion/profiles/' + this.id)),
      error: '',
    });
  },
  report() {
    return reportObject('STATUS', this.id);
  },
  async apply(e) {
    if (this.data.saving) return;
    this.setData({ saving: true });
    try {
      await api('/api/match/applications', 'POST', {
        source: e.currentTarget.dataset.source || 'PROFILE',
        targetUserId: this.id,
        context: '你好，想和你一起做搭子',
      });
      wx.showToast({ title: '申请已发送', icon: 'success' });
    } finally {
      this.setData({ saving: false });
    }
  },
});
