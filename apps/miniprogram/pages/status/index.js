
const { canInteract, api, screen } = require('../../utils/companion');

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
    try {
      const [words, me] = await Promise.all([
        api('/api/companion/status-words'),
        api('/api/companion/me'),
      ]);

      this.setData({
        groups: [
          { key: 'MOOD', label: '♥ 心情类', words: words.MOOD || [] },
          { key: 'INTENT', label: '▦ 活动意图类', words: words.INTENT || [] },
        ],
        ...(me.status
          ? {
              group: me.status.groupName,
              mood: me.status.mood,
              text: me.status.text || '',
              existing: true,
            }
          : {}),
        error: '',
      });
    } catch (error) {
      this.showError(error);
    }
  },

  select(e) {
    this.setData({
      group: e.currentTarget.dataset.group,
      mood: e.currentTarget.dataset.mood,
      error: '',
    });
  },

  input(e) {
    this.setData({
      text: e.detail.value,
      error: '',
    });
  },

  showError(error) {
    const message =
      (error.data && error.data.message) ||
      error.message ||
      '操作失败，请稍后重试';

    this.setData({ error: message });
    wx.showToast({ title: message, icon: 'none' });
  },

  async save() {
    if (!canInteract('发布状态')) return;
    if (this.data.saving) return;

    if (!this.data.mood) {
      this.setData({ error: '请先选择一个状态词' });
      wx.showToast({ title: '请先选择一个状态词', icon: 'none' });
      return;
    }

    this.setData({ saving: true, error: '' });

    try {
      await api('/api/companion/status', 'PUT', {
        group: this.data.group,
        mood: this.data.mood,
        text: this.data.text,
      });

      wx.showToast({ title: '状态已更新', icon: 'success' });
      wx.navigateBack();
    } catch (error) {
      this.showError(error);
    } finally {
      this.setData({ saving: false });
    }
  },

  async clear() {
    if (this.data.saving) return;

    this.setData({ saving: true, error: '' });

    try {
      await api('/api/companion/status', 'DELETE');

      wx.showToast({ title: '状态已结束', icon: 'success' });
      wx.navigateBack();
    } catch (error) {
      this.showError(error);
    } finally {
      this.setData({ saving: false });
    }
  },
});
