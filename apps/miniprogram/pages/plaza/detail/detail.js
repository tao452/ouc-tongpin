// US-12 需求详情：列表卡片点进来的真实页面，并复用 #108 申请接口发起 NEEDS 申请。
const { request } = require('../../../utils/request.js');
const { getToken } = require('../../../utils/storage.js');
const { reportObject } = require('../../../utils/companion.js');

Page({
  data: {
    id: '',
    detail: null,
    loading: true,
    error: '',
    distanceText: '距离未测',
    showApply: false,
    applying: false,
    applied: false,
    context: '',
  },

  onLoad(options) {
    const id = String((options && options.id) || '');
    if (!/^\d+$/.test(id) || Number(id) <= 0) {
      this.setData({ loading: false, error: '需求不存在或已关闭' });
      return;
    }
    // 列表页带来的距离只用于展示兜底；详情接口未传坐标时 distance 为 null。
    const fallback = options && options.distance ? Number(options.distance) : null;
    this.fallbackDistance = Number.isFinite(fallback) ? fallback : null;
    this.setData({ id });
    this.fetchDetail();
  },

  fetchDetail() {
    this.setData({ loading: true, error: '' });
    return request({
      url: '/api/match/needs/' + this.data.id,
      method: 'GET',
    })
      .then((res) => {
        const detail = (res && res.data) || null;
        if (!detail) {
          this.setData({ loading: false, error: '需求不存在或已关闭' });
          return;
        }
        const distance =
          typeof detail.distance === 'number' ? detail.distance : this.fallbackDistance;
        this.setData({
          detail,
          distanceText: typeof distance === 'number' ? `距离 ${distance} km` : '距离未测',
          loading: false,
        });
        wx.setNavigationBarTitle({ title: detail.title || '需求详情' });
      })
      .catch((err) => {
        const message = (err && err.data && err.data.message) || '详情加载失败，请稍后重试';
        this.setData({ loading: false, error: message });
      });
  },

  retry() {
    this.fetchDetail();
  },
  viewPublisher() {
    wx.navigateTo({ url: '/pages/person/index?id=' + this.data.detail.publisher.userId });
  },
  report() {
    return reportObject('NEED', this.data.id).catch(() => {});
  },

  openApply() {
    if (this.data.applied) {
      wx.showToast({ title: '已申请，等待对方回应', icon: 'none' });
      return;
    }
    if (!getToken()) {
      wx.showToast({ title: '请先登录后再申请', icon: 'none' });
      return;
    }
    this.setData({ showApply: true, context: '' });
  },

  closeApply() {
    if (!this.data.applying) this.setData({ showApply: false });
  },

  noop() {},

  onContextInput(e) {
    this.setData({ context: e.detail.value });
  },

  submitApply() {
    if (this.data.applying) return;
    const detail = this.data.detail;
    const publisher = detail && detail.publisher;
    if (!publisher || !publisher.userId) {
      wx.showToast({ title: '发布人信息不可用，暂不能申请', icon: 'none' });
      return;
    }
    this.setData({ applying: true });
    request({
      url: '/api/match/applications',
      method: 'POST',
      data: {
        source: 'NEEDS',
        targetUserId: Number(publisher.userId),
        demandId: Number(this.data.id),
        context: String(this.data.context || '')
          .trim()
          .slice(0, 200),
      },
    })
      .then(() => {
        wx.showToast({ title: '申请已发送', icon: 'success' });
        this.setData({ showApply: false, applied: true, applying: false });
      })
      .catch((err) => {
        const status = err && err.statusCode;
        this.setData({ applying: false });
        if (status === 409) {
          this.setData({ showApply: false, applied: true });
          wx.showToast({ title: '你已经申请过，请勿重复提交', icon: 'none' });
        } else if (status === 403) {
          this.setData({ showApply: false });
          wx.showModal({
            title: '需要先完成学号认证',
            content: '认证为同校同学后即可申请成为搭子',
            confirmText: '去认证',
            success: (result) => {
              if (result.confirm) wx.navigateTo({ url: '/pages/student-verify/index' });
            },
          });
        }
        // 其余错误 request.js 已统一提示，这里保留弹窗让用户修改后重试。
      });
  },
});
