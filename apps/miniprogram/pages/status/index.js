const { api, screen } = require('../../utils/companion');
screen({
  data: {
    groups: [],
    group: 'INTENT',
    mood: '',
    text: '',
    saving: false,
    error: '',
    existing: false,
  },
  async onLoad() {
    const [words, me] = await Promise.all([
      api('/api/companion/status-words'),
      api('/api/companion/me'),
    ]);
    this.setData({
      groups: [
        { key: 'MOOD', label: '♥ 心情类', words: words.MOOD },
        { key: 'INTENT', label: '▦ 活动意图类', words: words.INTENT },
      ],
      ...(me.status
        ? { group: me.status.groupName, mood: me.status.mood, text: me.status.text, existing: true }
        : {}),
    });
  },
  select(e) {
    this.setData({ group: e.currentTarget.dataset.group, mood: e.currentTarget.dataset.mood });
  },
  input(e) {
    this.setData({ text: e.detail.value });
  },
  async save() {
    if (this.data.saving) return;
    if (!this.data.mood) throw new Error('先选一个状态词');
    this.setData({ saving: true });
    try {
      await api('/api/companion/status', 'PUT', {
        group: this.data.group,
        mood: this.data.mood,
        text: this.data.text,
      });
      wx.showToast({ title: '状态已更新' });
      wx.navigateBack();
    } finally {
      this.setData({ saving: false });
    }
  },
  async clear() {
    await api('/api/companion/status', 'DELETE');
    wx.navigateBack();
  },
});
