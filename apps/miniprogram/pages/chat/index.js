
const { canInteract, api, screen, timestamp } = require('../../utils/companion');

// 破冰话题分类配置
const TOPIC_GROUPS = [
  {
    name: '兴趣爱好',
    topics: [
      { text: '有什么想推荐的电影？', icon: '🎬', tag: '影视推荐' },
      { text: '最近在看什么书？', icon: '📚', tag: '阅读分享' },
      { text: '想一起尝试什么运动？', icon: '🏃', tag: '运动兴趣' },
      { text: '最近想参加什么活动？', icon: '🎧', tag: '兴趣探索' }
    ]
  },
  {
    name: '校园生活',
    topics: [
      { text: '最喜欢校园里的哪个角落？', icon: '📍', tag: '校园探索' },
      { text: '你通常在哪个食堂吃饭？', icon: '🍜', tag: '美食分享' },
      { text: '下次一起去看海吗？', icon: '🌊', tag: '校园生活' },
      { text: '自习时喜欢安静还是讨论？', icon: '📖', tag: '学习交流' }
    ]
  },
  {
    name: '轻松日常',
    topics: [
      { text: '你更喜欢清晨还是傍晚？', icon: '☀️', tag: '生活习惯' },
      { text: '今天有什么开心的小事？', icon: '✨', tag: '日常分享' },
      { text: '这周哪天有空？', icon: '📅', tag: '时间安排' },
      { text: '我们约在哪里见面？', icon: '🤝', tag: '见面计划' }
    ]
  }
];

// 根据后端返回的 topics 生成前端分类
function buildTopicGroups(topics) {
  const backendTopics = Array.isArray(topics) ? topics : [];
  const topicSet = new Set(backendTopics);

  return TOPIC_GROUPS
    .map(group => ({
      name: group.name,
      topics: group.topics.filter(topic => topicSet.has(topic.text))
    }))
    .filter(group => group.topics.length > 0);
}

screen({
  data: {
    conversation: null,
    messages: [],
    text: '',
    sending: false,

    // 破冰话题分类
    topicGroups: [],
    activeTopicGroup: 0,

    reviewOpen: false,
    rating: 5,
    reviewText: '',
    reviewing: false,
    error: '',
    scrollTo: '',
  },

  onLoad(options) {
    this.id = Number(options.id);
    this.active = false;
  },

  async onShow() {
    this.active = true;
    await this.refresh();

    clearInterval(this.timer);

    this.timer = setInterval(() => {
      if (this.active) {
        this.refresh().catch(() => {});
      }
    }, 5000);
  },

  onHide() {
    this.active = false;
    clearInterval(this.timer);
  },

  onUnload() {
    this.active = false;
    clearInterval(this.timer);
  },

  // 刷新会话和消息
  async refresh() {
    if (this.refreshing) return;

    this.refreshing = true;

    try {
      const c = await api(
        '/api/companion/conversations/' + this.id
      );

      // 根据 M5 返回的话题生成分类
      const topicGroups = buildTopicGroups(c.topics);

      const last = this.data.messages.length
        ? this.data.messages[this.data.messages.length - 1].id
        : 0;

      const incoming = await api(
        '/api/companion/conversations/' +
        this.id +
        '/messages?after=' +
        last
      );

      const seen = new Set(
        this.data.messages.map(x => x.id)
      );

      const messages = this.data.messages.concat(
        incoming
          .filter(x => !seen.has(x.id))
          .map(x => ({
            ...x,
            time: timestamp(x.createdAt).slice(11)
          }))
      );

      this.setData({
        conversation: c,
        topicGroups,
        activeTopicGroup: Math.min(
          this.data.activeTopicGroup,
          Math.max(topicGroups.length - 1, 0)
        ),
        messages,
        scrollTo: incoming.length
          ? 'message-' + messages[messages.length - 1].id
          : this.data.scrollTo,
        error: '',
      });

    } finally {
      this.refreshing = false;
    }
  },

  // 输入框内容变化
  input(e) {
    this.setData({
      [e.currentTarget.dataset.field]: e.detail.value
    });
  },

  // 切换话题分类
  selectTopicGroup(e) {
    const index = Number(e.currentTarget.dataset.index);

    if (
      !Number.isInteger(index) ||
      index < 0 ||
      index >= this.data.topicGroups.length
    ) {
      return;
    }

    this.setData({
      activeTopicGroup: index
    });
  },

  // 点击话题卡，填入聊天输入框
  topic(e) {
    const text = e.currentTarget.dataset.text;

    if (!text) return;

    this.setData({
      text
    });
  },

  // 发送消息
  async send() {
    if (!canInteract('发送消息')) return;
    const text = this.data.text.trim();

    if (!text || this.data.sending) return;

    this.setData({
      sending: true
    });

    if (!this.pending || this.pending.text !== text) {
      this.pending = {
        text,
        clientId:
          'msg_' +
          Date.now() +
          '_' +
          Math.random().toString(36).slice(2, 12),
      };
    }

    try {
      await api(
        '/api/companion/conversations/' +
        this.id +
        '/messages',
        'POST',
        this.pending
      );

      this.pending = null;

      this.setData({
        text: ''
      });

      await this.refresh();

    } finally {
      this.setData({
        sending: false
      });
    }
  },

  // 确认到场
  attend() {
    wx.showModal({
      title: '确认已经到场',
      content: '请在实际见面后确认。双方确认到场后可互评并积累信用。',
      success: (r) => {
        if (r.confirm) {
          api(
            '/api/companion/conversations/' +
            this.id +
            '/attendance',
            'POST'
          )
            .then(() => this.refresh())
            .catch(() => {});
        }
      },
    });
  },

  // 打开匿名互评
  openReview() {
    this.setData({
      reviewOpen: true
    });
  },

  // 关闭匿名互评
  closeReview() {
    this.setData({
      reviewOpen: false
    });
  },

  // 选择评分
  rate(e) {
    this.setData({
      rating: Number(e.currentTarget.dataset.value)
    });
  },

  // 提交匿名互评
  async submitReview() {
    if (this.data.reviewing) return;

    this.setData({
      reviewing: true
    });

    try {
      await api(
        '/api/companion/conversations/' +
        this.id +
        '/reviews',
        'POST',
        {
          rating: this.data.rating,
          text: this.data.reviewText,
        }
      );

      this.setData({
        reviewOpen: false
      });

      wx.showToast({
        title: '互评已提交'
      });

      await this.refresh();

    } finally {
      this.setData({
        reviewing: false
      });
    }
  },

  // 举报或提交履约纠纷
  report() {
    wx.showActionSheet({
      itemList: [
        '举报对话内容',
        '提交履约纠纷'
      ],

      success: (r) => {
        wx.showModal({
          title: r.tapIndex === 0
            ? '举报内容'
            : '履约纠纷',

          editable: true,
          placeholderText: '请说明具体情况',

          success: (m) => {
            if (m.confirm && m.content) {
              api(
                '/api/companion/tickets',
                'POST',
                {
                  type: r.tapIndex === 0
                    ? 'REPORT'
                    : 'DISPUTE',
                  objectType: 'CONVERSATION',
                  objectId: this.id,
                  reason: m.content,
                }
              )
                .then(() => {
                  wx.showToast({
                    title: '已提交运营核查'
                  });
                })
                .catch(() => {});
            }
          },
        });
      },
    });
  },
});
