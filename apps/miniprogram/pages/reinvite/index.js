
const { api, screen } = require('../../utils/companion');

screen({
  data: {
    conversationId: '',
    nickname: '同校同学',

    // 活动类型与广场/首页一致（#141 已将散步合并进运动）
    scenes: ['运动', '学习', '美食', '娱乐', '其他'],
    selectedScene: '运动',

    content: '最近有空吗？想和你再一起约个活动！',

    sending: false,
    sent: false,
    error: '',
  },

  onLoad(options) {
    const conversationId = String(options.conversationId || '');

    let nickname = '同校同学';
    try {
      nickname = options.nickname
        ? decodeURIComponent(options.nickname)
        : nickname;
    } catch (e) {
      nickname = '同校同学';
    }

    if (!/^[1-9]\d*$/.test(conversationId)) {
      this.setData({
        error: '对话信息无效，请返回搭子簿重新进入',
      });
      return;
    }

    // 从搭子簿进入时带上上次的活动分组，作为再约的默认上下文
    const scene = String(options.scene || '');
    this.setData({
      conversationId,
      nickname,
      ...(this.data.scenes.includes(scene) ? { selectedScene: scene } : {}),
    });
  },

  selectScene(e) {
    if (this.data.sending || this.data.sent) return;
    this.setData({
      selectedScene: e.currentTarget.dataset.scene,
      error: '',
    });
  },

  onContentInput(e) {
    if (this.data.sending || this.data.sent) return;
    this.setData({
      content: e.detail.value,
      error: '',
    });
  },

  cancel() {
    wx.navigateBack();
  },

  // 真正发送再约消息
  async sendInvitation() {
    const {
      conversationId,
      selectedScene,
      content,
      sending,
      sent,
    } = this.data;

    if (sending || sent) return;

    if (!conversationId) {
      wx.showToast({
        title: '对话信息无效',
        icon: 'none',
      });
      return;
    }

    const invitationContent = content.trim();

    if (!invitationContent) {
      wx.showToast({
        title: '请填写邀请内容',
        icon: 'none',
      });
      return;
    }

    const text =
      '【再约邀请】活动：' +
      selectedScene +
      '\n' +
      invitationContent;

    // 服务端按 Unicode 码点校验完整消息（包含邀请前缀）。
    if (Array.from(text).length > 500) {
      wx.showToast({
        title: '邀请内容不能超过500字',
        icon: 'none',
      });
      return;
    }

    this.setData({
      sending: true,
      error: '',
    });

    // 失败重试时复用同一个 clientId
    if (!this.pending || this.pending.text !== text) {
      this.pending = {
        clientId:
          'msg_' +
          Date.now() +
          '_' +
          Math.random().toString(36).slice(2, 12),
        text,
      };
    }

    try {
      const result = await api(
        '/api/companion/conversations/' +
          conversationId +
          '/messages',
        'POST',
        this.pending
      );

      // 响应不完整时保留原标识，重试由服务端按 clientId 去重。
      if (!result || !/^[1-9]\d*$/.test(String(result.id))) {
        throw new Error('未确认发送结果，请重试');
      }
      this.pending = null;

      // 只有服务端返回成功后才展示成功页面
      this.setData({
        sent: true,
        error: '',
      });

    } finally {
      this.setData({
        sending: false,
      });
    }
  },

  // 返回原来的消息页
  backToBuddies() {
    wx.navigateBack({
      delta: 1,
    });
  },
});
