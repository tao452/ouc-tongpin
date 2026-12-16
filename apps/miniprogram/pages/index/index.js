const { api, requireVerify } = require('../../utils/companion');
Page({
  data: {
    scenes: ['不限', '运动', '学习', '美食', '娱乐'],
    icons: ['✦', '🏀', '📖', '🍜', '🎬'],
    selected: '不限',
    matching: false,
    matched: false,
    recommendations: [],
    expandedReasonId: null,
    daily: [],
    statuses: [],
    error: '',
  },
  async onShow() {
    try {
      await Promise.all([this.loadDaily(), this.loadStatuses()]);
    } catch (error) {
      this.showError(error);
    }
  },
  async loadStatuses() {
    this.setData({ statuses: await api('/api/companion/statuses') });
  },
  onSceneTap(e) {
    this.matchRequestId = (this.matchRequestId || 0) + 1;
    this.setData({
      selected: e.currentTarget.dataset.scene,
      matched: false,
      matching: false,
      recommendations: [],
    });
  },
  async loadDaily() {
    this.pool = (await api('/api/match/recommendations', 'POST', { size: 20 })) || [];
    this.onRotateDailyTap();
  },
  onRotateDailyTap() {
    const pool = this.pool || [];
    this.offset =
      this.offset == null
        ? Math.floor(Date.now() / 86400000) % Math.max(1, pool.length)
        : (this.offset + 2) % Math.max(1, pool.length);
    this.setData({
      daily: pool.slice(this.offset).concat(pool.slice(0, this.offset)).slice(0, 2),
      error: '',
    });
  },

  // 展开或收起推荐理由
  toggleReason(e) {
    const id = Number(e.currentTarget.dataset.id);

    this.setData({
      expandedReasonId:
        this.data.expandedReasonId === id ? null : id
    });
  },

  async doMatch() {
    if (this.data.matching) return;
    const requestId = (this.matchRequestId || 0) + 1;
    this.matchRequestId = requestId;
    this.setData({ matching: true, error: '' });
    try {
      const recommendations = await api('/api/match/recommendations', 'POST', {
        scene: this.data.selected === '不限' ? null : this.data.selected,
        size: 10,
      });
      if (requestId !== this.matchRequestId) return;
      this.setData({ recommendations: recommendations || [], matched: true }, () => {
        wx.pageScrollTo({ selector: '#match-results', duration: 250 });
      });
    } catch (error) {
      if (requestId === this.matchRequestId) this.showError(error);
    } finally {
      if (requestId === this.matchRequestId) this.setData({ matching: false });
    }
  },
  onMatchTap() {
    return this.doMatch();
  },
  showError(error) {
    const message = (error.data && error.data.message) || error.message || '暂时无法完成，请重试';
    this.setData({ error: message });
    wx.showToast({ title: message, icon: 'none' });
  },
  onProfileTap(e) {
    wx.navigateTo({
      url: '/pages/person/index?id=' + e.currentTarget.dataset.id,
      fail: (error) => this.showError(error),
    });
  },
  onSearchTap() {
    wx.switchTab({ url: '/pages/plaza/index' });
  },
  async onApplyTap(e) {
    try {
      await api('/api/match/applications', 'POST', {
        source: 'PROFILE',
        targetUserId: Number(e.currentTarget.dataset.id),
        context: '从首页推荐认识你，一起做搭子吧',
      });
      wx.showToast({ title: '申请已发送', icon: 'success' });
    } catch (error) {
      if (!requireVerify(error)) this.showError(error);
    }
  },
  noop() {},
});
