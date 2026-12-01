const { api, screen, timestamp } = require('../../utils/companion');
screen({
  data: {
    conversation: null,
    messages: [],
    text: '',
    sending: false,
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
    this.timer = setInterval(() => {
      if (this.active) this.refresh().catch(() => {});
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
  async refresh() {
    if (this.refreshing) return;
    this.refreshing = true;
    try {
      const c = await api('/api/companion/conversations/' + this.id);
      const last = this.data.messages.length
        ? this.data.messages[this.data.messages.length - 1].id
        : 0;
      const incoming = await api(
        '/api/companion/conversations/' + this.id + '/messages?after=' + last
      );
      const seen = new Set(this.data.messages.map((x) => x.id));
      const messages = this.data.messages.concat(
        incoming
          .filter((x) => !seen.has(x.id))
          .map((x) => ({ ...x, time: timestamp(x.createdAt).slice(11) }))
      );
      this.setData({
        conversation: c,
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
  input(e) {
    this.setData({ [e.currentTarget.dataset.field]: e.detail.value });
  },
  async send() {
    const text = this.data.text.trim();
    if (!text || this.data.sending) return;
    this.setData({ sending: true });
    if (!this.pending || this.pending.text !== text)
      this.pending = {
        text,
        clientId: 'msg_' + Date.now() + '_' + Math.random().toString(36).slice(2, 12),
      };
    try {
      await api('/api/companion/conversations/' + this.id + '/messages', 'POST', this.pending);
      this.pending = null;
      this.setData({ text: '' });
      await this.refresh();
    } finally {
      this.setData({ sending: false });
    }
  },
  topic(e) {
    this.setData({ text: e.currentTarget.dataset.text });
  },
  attend() {
    wx.showModal({
      title: '确认已经到场',
      content: '请在实际见面后确认。双方确认到场后可互评并积累信用。',
      success: (r) => {
        if (r.confirm)
          api('/api/companion/conversations/' + this.id + '/attendance', 'POST')
            .then(() => this.refresh())
            .catch(() => {});
      },
    });
  },
  openReview() {
    this.setData({ reviewOpen: true });
  },
  closeReview() {
    this.setData({ reviewOpen: false });
  },
  rate(e) {
    this.setData({ rating: Number(e.currentTarget.dataset.value) });
  },
  async submitReview() {
    if (this.data.reviewing) return;
    this.setData({ reviewing: true });
    try {
      await api('/api/companion/conversations/' + this.id + '/reviews', 'POST', {
        rating: this.data.rating,
        text: this.data.reviewText,
      });
      this.setData({ reviewOpen: false });
      wx.showToast({ title: '互评已提交' });
      await this.refresh();
    } finally {
      this.setData({ reviewing: false });
    }
  },
  report() {
    wx.showActionSheet({
      itemList: ['举报对话内容', '提交履约纠纷'],
      success: (r) => {
        wx.showModal({
          title: r.tapIndex === 0 ? '举报内容' : '履约纠纷',
          editable: true,
          placeholderText: '请说明具体情况',
          success: (m) => {
            if (m.confirm && m.content)
              api('/api/companion/tickets', 'POST', {
                type: r.tapIndex === 0 ? 'REPORT' : 'DISPUTE',
                objectType: 'CONVERSATION',
                objectId: this.id,
                reason: m.content,
              })
                .then(() => wx.showToast({ title: '已提交运营核查' }))
                .catch(() => {});
          },
        });
      },
    });
  },
});
