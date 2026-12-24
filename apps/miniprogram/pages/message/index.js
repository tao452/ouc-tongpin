const { api, screen, timestamp } = require('../../utils/companion');

const GROUPS = ['运动', '学习', '美食', '娱乐', '其他'];

screen({
  data: {
    tab: 'chat', // chat=最近对话（含尚未加为搭子的会话）, buddies=我的搭子/搭子簿（显式好友清单）
    bookMode: false, // 从顶部「搭子簿」入口进入时开启分组视图
    groupsList: GROUPS,
    groups: [],
    items: [],
    buddies: [],
    loading: false,
    error: '',
    editing: null,
    editNote: '',
    editGroup: '其他',
    saving: false,
  },

  // 页面显示时加载数据
  async onShow() {
    await this.load();
  },

  // 分别加载对话列表与搭子簿：两者数据源独立，不再由同一列表派生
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

      // 搭子簿：档案与私有备注来自 buddy_relation，按活动类型分组展示
      const buddies = rawBuddies.map((item) => {
        const unavailable = !!item.unavailable;
        const tags = unavailable
          ? []
          : (item.interestTags || []).concat(item.wantTags || []).slice(0, 3);
        const note = item.note || '';
        const groupName = GROUPS.includes(item.groupName) ? item.groupName : '其他';
        return {
          id: item.id,
          conversationId: item.conversationId,
          userId: item.userId,
          nickname: item.nickname || (unavailable ? '已注销同学' : '同校同学'),
          initial: (item.nickname || (unavailable ? '已' : '同'))[0],
          unavailable,
          verified: !unavailable && !!item.verified,
          credit: !unavailable && item.credit && item.credit.score != null ? item.credit.score : null,
          tags,
          tagText: tags.join(' / ') || (unavailable ? '该账号已注销' : '还没有填写兴趣标签'),
          note,
          noteText: note ? '备注：' + note : '写个备注，方便下次再约',
          hasNote: !!note,
          groupName,
          bio: item.bio || '还没有填写介绍',
          addedAt: timestamp(item.addedAt),
        };
      });

      const groups = GROUPS.map((name) => {
        const members = buddies.filter((b) => b.groupName === name);
        return { name, count: members.length, buddies: members };
      }).filter((g) => g.count > 0);

      this.setData({
        items,
        buddies,
        groups,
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

  // 打开搭子簿（同频对话页顶部入口）
  openBuddyBook() {
    this.setData({
      tab: 'buddies',
      bookMode: true,
    });
  },

  // 切换 Tab
  switchTab(e) {
    const tab = e.currentTarget.dataset.tab;
    this.setData({
      tab,
      bookMode: tab === 'buddies',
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

  // 打开备注与分组编辑（仅自己可见）
  openNote(e) {
    const userId = Number(e.currentTarget.dataset.userid);
    const buddy = this.data.buddies.find((b) => b.userId === userId);
    if (!buddy) return;
    this.setData({
      editing: { userId, nickname: buddy.nickname },
      editNote: buddy.note || '',
      editGroup: buddy.groupName || '其他',
    });
  },

  closeNote() {
    this.setData({ editing: null });
  },

  noop() {},

  selectEditGroup(e) {
    this.setData({ editGroup: e.currentTarget.dataset.group });
  },

  onNoteInput(e) {
    this.setData({ editNote: e.detail.value });
  },

  async saveNote() {
    if (this.data.saving || !this.data.editing) return;
    const note = this.data.editNote || '';
    if (Array.from(note).length > 100) {
      wx.showToast({ title: '备注不能超过100字', icon: 'none' });
      return;
    }
    this.setData({ saving: true });
    try {
      await api('/api/companion/buddies/' + this.data.editing.userId + '/note', 'PUT', {
        note,
        groupName: this.data.editGroup,
      });
      wx.showToast({ title: '已保存到搭子簿' });
      this.setData({ editing: null });
      await this.load();
    } finally {
      this.setData({ saving: false });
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

  // 打开再约页面，带上搭子簿的活动分组作为上次上下文
  reInvite(e) {
    const conversationId = e.currentTarget.dataset.id;
    const nickname = e.currentTarget.dataset.name || '同校同学';
    const scene = e.currentTarget.dataset.scene || '其他';
    if (!conversationId) {
      wx.showToast({ title: '还没有对话，先发消息吧', icon: 'none' });
      return;
    }

    wx.navigateTo({
      url: '/pages/reinvite/index?conversationId=' +
        encodeURIComponent(conversationId) +
        '&nickname=' +
        encodeURIComponent(nickname) +
        '&scene=' +
        encodeURIComponent(scene),
    });
  },
});
