const { api } = require('../../utils/companion');

Component({
  data: {
    visible: false,
    targetName: '',
    sourceLabel: '',
    context: '',
    sending: false,
    state: 'editing',
    error: '',
    errorStatus: 0,
  },

  methods: {
    // 打开申请弹窗
    open(options) {
      if (this.data.sending) return;

      this.application = {
        source: options.source,
        targetUserId: Number(options.targetUserId),
      };

      // 需求详情入口需要携带需求 ID
      if (options.source === 'NEEDS') {
        this.application.demandId = Number(options.demandId);
      }

      this.setData({
        visible: true,
        targetName: options.targetName || '同校同学',
        sourceLabel: options.sourceLabel || '同频推荐',
        context: options.context || '',
        sending: false,
        state: 'editing',
        error: '',
        errorStatus: 0,
      });
    },

    // 关闭弹窗
    close() {
      if (this.data.sending) return;

      this.setData({
        visible: false,
      });

      this.triggerEvent('close');
    },

    // 编辑申请留言
    onContextInput(e) {
      this.setData({
        context: e.detail.value,
        error: '',
      });
    },

    // 阻止遮罩层滚动
    noop() {},

    // 发送申请
    async submit() {
      if (
        this.data.sending ||
        this.data.state === 'success'
      ) return;

      this.setData({
        sending: true,
        state: 'sending',
        error: '',
        errorStatus: 0,
      });

      try {
        await api('/api/match/applications', 'POST', {
          ...this.application,
          context: this.data.context.trim(),
        });

        // 后端返回成功后才显示成功状态
        this.setData({
          state: 'success',
        });

        this.triggerEvent('success');

      } catch (error) {
        const status = Number(error.statusCode) || 0;

        const message =
          status === 403
            ? '请先完成学生邮箱认证'
            : (error.data && error.data.message) ||
              error.message ||
              '发送失败，请稍后重试';
        this.setData({
          state: 'failed',
          error: message,
          errorStatus: status,
        });

        // 重复申请时通知父页面
        if (status === 409) {
          this.triggerEvent('duplicate');
        }

      } finally {
        this.setData({
          sending: false,
        });
      }
    },

    // 返回编辑页面，保留原留言
    backToEdit() {
      this.setData({
        state: 'editing',
        error: '',
        errorStatus: 0,
      });
    },

    // 查看我的申请
    viewApplications() {
      this.close();

      wx.navigateTo({
        url: '/pages/applications/index',
      });
    },

    // 跳转到学生邮箱认证页面
    goVerify() {
      this.close();

      wx.navigateTo({
        url: '/pages/web-verify/index',
      });
    },
  },
});
