const { api, screen } = require('../../utils/companion');
screen({
  data: { items: [], error: '' },
  async onShow() {
    this.setData({ items: await api('/api/companion/conversations'), error: '' });
  },
  open(e) {
    wx.navigateTo({
      url: '/pages/chat/index?id=' + e.currentTarget.dataset.id,
      fail: (error) => this.setData({ error: error.errMsg || '暂时无法打开对话，请重试' }),
    });
  },
  applications() {
    wx.navigateTo({ url: '/pages/applications/index' });
  },
  match() {
    wx.switchTab({ url: '/pages/index/index' });
  },
});
