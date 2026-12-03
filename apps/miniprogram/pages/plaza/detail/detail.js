// US-12 需求详情：列表卡片点进来的真实页面，并复用 #108 申请接口发起 NEEDS 申请。
const { request } = require('../../../utils/request.js');
const { getToken } = require('../../../utils/storage.js');
const { reportObject } = require('../../../utils/companion.js');
const config = require('../../../config.js');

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

  // Mock 模式：从广场已缓存的数据中查找对应需求
  if (config.localDemo) {
    const rows = wx.getStorageSync('plazaNeeds') || [];

    const item = rows.find(
      row => String(row.id) === String(this.data.id)
    );

    if (!item) {
      this.setData({
        loading: false,
        error: '未找到该需求，请返回广场刷新列表'
      });
      return Promise.resolve();
    }

    // Mock 发布人信息
    const publishers = {
      '60': { userId: '1001', nickname: '小林', avatar: null },
      '61': { userId: '1002', nickname: '小周', avatar: null },
      '62': { userId: '1003', nickname: '小陈', avatar: null },
      '63': { userId: '1004', nickname: '小雨', avatar: null },
      '64': { userId: '1005', nickname: '小许', avatar: null },
      '65': { userId: '1006', nickname: '小张', avatar: null },
      '66': { userId: '1007', nickname: '小王', avatar: null },
      '67': { userId: '1008', nickname: '小刘', avatar: null },
      '68': { userId: '1009', nickname: '小赵', avatar: null },
      '69': { userId: '1010', nickname: '小杨', avatar: null },
      '70': { userId: '1011', nickname: '小吴', avatar: null },
      '71': { userId: '1012', nickname: '小郑', avatar: null },
      '72': { userId: '1013', nickname: '小孙', avatar: null },
      '73': { userId: '1014', nickname: '小李', avatar: null },
      '74': { userId: '1015', nickname: '小何', avatar: null },
      '75': { userId: '1016', nickname: '小唐', avatar: null }
    };

    const detail = {
      ...item,
      publisher: item.publisher || publishers[String(item.id)] || {
        userId: '1001',
        nickname: '同校同学',
        avatar: null
      }
    };

    const distance =
      typeof detail.distance === 'number'
        ? detail.distance
        : this.fallbackDistance;

    this.setData({
      detail,
      distanceText: typeof distance === 'number'
        ? `距离 ${distance} km`
        : '距离未测',
      loading: false
    });

    wx.setNavigationBarTitle({
      title: detail.title || '需求详情'
    });

    return Promise.resolve(detail);
  }

  // 真实接口模式：根据 ID 请求后端
  return request({
    url: '/api/match/needs/' + this.data.id,
    method: 'GET'
  })
    .then(res => {
      const detail = (res && res.data) || null;

      if (!detail) {
        this.setData({
          loading: false,
          error: '需求不存在或已关闭'
        });
        return;
      }

      const distance =
        typeof detail.distance === 'number'
          ? detail.distance
          : this.fallbackDistance;

      this.setData({
        detail,
        distanceText: typeof distance === 'number'
          ? `距离 ${distance} km`
          : '距离未测',
        loading: false
      });

      wx.setNavigationBarTitle({
        title: detail.title || '需求详情'
      });
    })
    .catch(err => {
      const message =
        (err && err.data && err.data.message) ||
        '详情加载失败，请稍后重试';

      this.setData({
        loading: false,
        error: message
      });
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
