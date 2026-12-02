const { api, screen, timestamp } = require('../../utils/companion');
screen({
  data: {
    tab: 'chat', // chat=最近对话, buddies=我的搭子
    items: [],
    buddies: [],
    error: '',
  },
  async onShow() {
    const rows = await api('/api/companion/conversations');
    const items = Array.isArray(rows) ? rows : [];
    // 搭子视图：只从已有字段派生，不依赖任何新接口。
    const buddies = items.map((item) => {
      const p = item.counterpart || {};
      const tags = (p.interestTags || []).concat(p.skillTags || []).slice(0, 3);
      return {
        id: item.id,
        userId: p.userId,
        nickname: p.nickname || '同校同学',
        initial: (p.nickname || '同')[0],
        verified: !!p.verified,
        credit: p.credit && p.credit.score != null ? p.credit.score : 80,
        tags,
        tagText: tags.join(' / ') || '还没有填写兴趣标签',
        bio: p.bio || '还没有填写介绍',
        matchedAt: timestamp(item.createdAt),
        lastMessage: item.lastMessage,
      };
    });
    this.setData({ items, buddies, error: '' });
  },
  switchTab(e) {
    this.setData({ tab: e.currentTarget.dataset.tab });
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
