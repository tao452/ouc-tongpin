const { canInteract, api } = require('../../utils/companion');
// 只在同一兼容等级、相差不超过 5 分的候选人中加权抽取，不改变契合度。
function pickBatch(candidates) {
  const pool = candidates.slice();
  const batch = [];
  while (pool.length && batch.length < 3) {
    const first = pool[0];
    const peers = pool.filter(
      (item) => item.compatible === first.compatible && first.score - item.score <= 5
    );
    const weight = (item) => 6 - (first.score - item.score);
    let draw = Math.random() * peers.reduce((sum, item) => sum + weight(item), 0);
    const chosen = peers.find((item) => {
      draw -= weight(item);
      return draw < 0;
    }) || first;
    batch.push(pool.splice(pool.indexOf(chosen), 1)[0]);
  }
  return batch.sort((a, b) => Number(b.compatible) - Number(a.compatible) || b.score - a.score);
}

Page({
  data: {
    scenes: ['不限', '运动', '学习', '美食', '娱乐'],
    icons: ['✦', '🏀', '📖', '🍜', '🎬'],
    selected: '不限',
    matching: false,
    matched: false,
    exhausted: false,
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
    if (e.currentTarget.dataset.scene === this.data.selected) return;
    this.matchRequestId = (this.matchRequestId || 0) + 1;
    this.seenIds = [];
    this.setData({
      selected: e.currentTarget.dataset.scene,
      matched: false,
      exhausted: false,
      expandedReasonId: null,
      error: '',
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
      const scene = this.data.selected === '不限' ? null : this.data.selected;
      const seen = this.data.exhausted ? [] : this.seenIds || [];
      const candidates = (await api('/api/match/recommendations', 'POST', {
        scene,
        sceneOnly: !!scene,
        excludeUserIds: seen,
        size: 10,
      })) || [];
      if (requestId !== this.matchRequestId) return;
      const recommendations = pickBatch(candidates);
      this.seenIds = seen.concat(recommendations.map((item) => item.userId));
      this.setData({
        recommendations,
        matched: true,
        exhausted: this.seenIds.length > 0 && candidates.length === recommendations.length,
        expandedReasonId: null,
      }, () => {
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

  // 打开申请弹窗
  onApplyTap(e) {
    if (!canInteract('申请搭子')) return;

    const { id, name } = e.currentTarget.dataset;
    const sheet = this.selectComponent('#applicationSheet');

    if (!sheet) return;

    wx.hideTabBar({ animation: false });

    sheet.open({
      source: 'PROFILE',
      targetUserId: Number(id),
      targetName: name || '同校同学',
      sourceLabel: '首页推荐',
      context: '你好，想和你一起做搭子！',
    });
  },

  // 关闭申请弹窗后恢复底部导航栏
  onApplyClose() {
    wx.showTabBar({ animation: false });
  },
  noop() {},
});
