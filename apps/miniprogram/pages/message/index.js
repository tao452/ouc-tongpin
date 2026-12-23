const { api, screen, timestamp } = require('../../utils/companion');

screen({
  data: {
    tab: 'chat', // chat=最近对话（含尚未加为搭子的会话）, buddies=我的搭子（显式好友清单）
    items: [],
    buddies: [],
    loading: false,
    error: '',
  },

  // 页面显示时加载数据
  async onShow() {
    await this.load();
  },

  // 分别加载对话列表与搭子好友列表：两者数据源独立，不再由同一列表派生
  async load() {
    if (this.data.loading) return;

    this.setData({
      loading: true,
      error: '',
    });

    try {
      const [rows, buddyRows] = await Promise.all([
        api('/api/companion/conversations'),
        api('/api/companion/buddies'),
      ]);
      const rawItems = Array.isArray(rows) ? rows : [];
      const rawBuddies = Array.isArray(buddyRows) ? buddyRows : [];
      const buddyUserIds = rawBuddies.map((b) => b.userId);
      const items = rawItems.map((item) => ({
        ...item,
        isBuddy: buddyUserIds.includes(item.counterpart && item.counterpart.userId),
      }));

      // 搭子视图：档案字段来自 buddy_relation，仅用于展示与再约/删除
      const buddies = rawBuddies.map((item) => {
        const tags = (item.interestTags || []).concat(item.wantTags || []).slice(0, 3);
        return {
          id: item.id,
          conversationId: item.conversationId,
          userId: item.userId,
          nickname: item.nickname || '同校同学',
          initial: (item.nickname || '同')[0],
          verified: !!item.verified,
          credit: item.credit && item.credit.score != null ? item.credit.score : 80,
          tags,
          tagText: tags.join(' / ') || '还没有填写兴趣标签',
          bio: item.bio || '还没有填写介绍',
          addedAt: timestamp(item.addedAt),
        };
      });

      this.setData({
        items,
        buddies,
        error: '',
      });
    } catch (error) {
      this.setData({
        error: error.errMsg || '加载失败，请重试',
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

  // 打开聊天（搭子卡片用 conversationId，可能为空）
  open(e) {
    const id = e.currentTarget.dataset.id;
    if (!id) {
      wx.showToast({ title: '还没有对话，先发消息吧', icon: 'none' });
      return;
    }
    wx.navigateTo({
      url: '/pages/chat/index?id=' + id,
      fail: (error) => {
        this.setData({
          error: error.errMsg || '暂时无法打开对话，请重试',
        });
      },
    });
  },

  // 从最近对话添加为搭子
  async addBuddy(e) {
    const conversationId = Number(e.currentTarget.dataset.id);
    try {
      await api('/api/companion/buddies', 'POST', { conversationId });
      wx.showToast({ title: '已添加为搭子' });
      await this.load();
    } catch (error) {
      this.setData({ error: error.errMsg || '添加失败，请重试' });
    }
  },

  // 从我的搭子删除（只解除好友关系，保留聊天记录）
  async removeBuddy(e) {
    const userId = Number(e.currentTarget.dataset.userid);
    const name = e.currentTarget.dataset.name || '这位同学';
    const res = await new Promise((resolve) => wx.showModal({
      title: '删除搭子',
      content: '确定将「' + name + '」从我的搭子移除吗？聊天记录会保留，对方也可能重新出现在推荐中。',
      success: resolve,
    }));
    if (!res.confirm) return;
    await this.doRemoveBuddy(userId);
  },

  async doRemoveBuddy(userId) {
    try {
      await api('/api/companion/buddies/' + userId, 'DELETE');
      wx.showToast({ title: '已删除搭子' });
      await this.load();
    } catch (error) {
      this.setData({ error: error.errMsg || '删除失败，请重试' });
    }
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
    if (!conversationId) {
      wx.showToast({ title: '还没有对话，先发消息吧', icon: 'none' });
      return;
    }

    wx.navigateTo({
      url: '/pages/reinvite/index?conversationId=' +
        encodeURIComponent(conversationId) +
        '&nickname=' +
        encodeURIComponent(nickname),
    });
  },
});
