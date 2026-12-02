const { api, screen, timestamp } = require('../../utils/companion');
screen({
  data: { role: 'INBOUND', items: [], error: '', busy: 0 },
  async onShow() {
    await this.load();
  },
  async load() {
    const rows = await api('/api/match/applications?role=' + this.data.role);
    this.setData({
      items: rows.map((x) => ({
        ...x,
        time: timestamp(x.createdAt),
        statusLabel:
          { PENDING: '等待回应', ACCEPTED: '已接受', REJECTED: '已婉拒' }[x.status] || x.status,
      })),
      error: '',
    });
  },
  async select(e) {
    this.setData({ role: e.currentTarget.dataset.role });
    await this.load();
  },
  async accept(e) {
    if (this.data.busy) return;
    const id = Number(e.currentTarget.dataset.id);
    this.setData({ busy: id });
    try {
      await api('/api/match/applications/' + id + '/accept', 'POST');
      wx.showToast({ title: '匹配成功' });
      await this.load();
      wx.switchTab({ url: '/pages/message/index' });
    } finally {
      this.setData({ busy: 0 });
    }
  },
  async reject(e) {
    await api('/api/companion/applications/' + e.currentTarget.dataset.id + '/reject', 'POST');
    await this.load();
  },
});
