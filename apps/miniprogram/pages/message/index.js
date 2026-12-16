const { api, screen, timestamp } = require('../../utils/companion');

screen({
  data: {
    tab: 'chat',
    items: [],
    buddies: [],
    loading: false,
    error: '',
  },

  // 页面显示时加载数据
  async onShow() {
    await this.load();
  },

  // 加载对话和搭子列表
  async load() {
    if (this.data.loading) return;

    this.setData({
      loading: true,
      error: '',
    });

    try {
      const rows = await api('/api/companion/conversations');
      const items = Array.isArray(rows) ? rows : [];

      // 从已有会话数据中提取搭子信息
      const buddies = items.map((item) => {
        const p = item.counterpart || {};

        const interestTags = Array.isArray(p.interestTags)
          ? p.interestTags
          : [];

        const skillTags = Array.isArray(p.skillTags)
          ? p.skillTags
          : [];

        const tags = interestTags.concat(skillTags).slice(0, 3);

        return {
          id: item.id,
          userId: p.userId,
          nickname: p.nickname || '同校同学',
          initial: (p.nickname || '同')[0],
          verified: !!p.verified,

          // 没有真实信用分时不展示
          credit:
            p.credit && p.credit.score != null
              ? p.credit.score
              : null,

          tags,
          tagText: tags.join(' / ') || '还没有填写兴趣标签',
          bio: p.bio || '还没有填写介绍',
          matchedAt: timestamp(item.createdAt),
          lastMessage: item.lastMessage || '',
        };
      });

      this.setData({
        items,
        buddies,
        error: '',
      });

    } finally {
      this.setData({
        loading: false,
      });
    }
  },

  // 重新加载
  retry() {
    return this.load();
  },

  // 切换 Tab
  switchTab(e) {
    this.setData({
      tab: e.currentTarget.dataset.tab,
    });
  },

  // 打开聊天
  open(e) {
    wx.navigateTo({
      url: '/pages/chat/index?id=' + e.currentTarget.dataset.id,
      fail: (error) => {
        this.setData({
          error: error.errMsg || '暂时无法打开对话，请重试',
        });
      },
    });
  },

  // 我的申请
  applications() {
    wx.navigateTo({
      url: '/pages/applications/index',
    });
  },

  // 去找搭子
  match() {
    wx.switchTab({
      url: '/pages/index/index',
    });
  },
  // 打开再约页面
  reInvite(e) {
    const conversationId = e.currentTarget.dataset.id;
    const nickname = e.currentTarget.dataset.name || '同校同学';

    wx.navigateTo({
      url: '/pages/reinvite/index?conversationId=' +
        encodeURIComponent(conversationId) +
        '&nickname=' +
        encodeURIComponent(nickname),
    });
  },
});
