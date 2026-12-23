const { request } = require('./request');
async function api(url, method = 'GET', data) {
  const app = getApp();
  if (app.loginPromise) await app.loginPromise;
  if (!app.globalData.token) throw new Error('登录未完成，请到我的页重试');
  const result = await request({ url, method, data, showLoading: false });
  return result && Object.prototype.hasOwnProperty.call(result, 'code') ? result.data : result;
}
function profileView(profile) {
  return {
    ...profile,
    initial: (profile.nickname || '同')[0],
    fields: [
      { name: '关于我', icon: '◉', text: profile.bio || '还没有填写介绍', color: 'blue' },
      {
        name: '我喜欢',
        icon: '♥',
        text: (profile.interestTags || []).join(' / ') || '等待发现共同爱好',
        color: 'pink',
      },
      {
        name: '我的雷点',
        icon: '⊘',
        text: (profile.tabooTags || []).join(' / ') || '尊重彼此的不同',
        color: 'pink',
      },
      {
        name: '我想找',
        icon: '♧',
        text: (profile.wantTags || []).join(' / ') || '遇见同频的朋友',
        color: 'green',
      },
    ],
  };
}
function screen(definition) {
  for (const key of Object.keys(definition)) {
    const fn = definition[key];
    if (typeof fn !== 'function') continue;
    definition[key] = function (...args) {
      const result = fn.apply(this, args);
      if (result && typeof result.catch === 'function')
        return result.catch((error) => {
          const message =
            (error.data && error.data.message) || error.message || '暂时无法完成，请重试';
          this.setData({ error: message });
          wx.showToast({ title: message, icon: 'none' });
        });
      return result;
    };
  }
  Page(definition);
}
function timestamp(value) {
  const raw = String(value || '');
  if (/(Z|[+-]\d{2}:?\d{2})$/i.test(raw)) {
    const epoch = Date.parse(raw);
    if (Number.isFinite(epoch)) {
      // 校园活动统一使用北京时间；带时区的服务端时间不能直接截断。
      return new Date(epoch + 8 * 3600000).toISOString().replace('T', ' ').slice(0, 16);
    }
  }
  return raw.replace('T', ' ').slice(0, 16);
}
function requireVerify(error) {
  if (!error || error.statusCode !== 403) return false;
  wx.showModal({
    title: '需要先完成学生邮箱认证',
    content: '认证为同校同学后即可申请成为搭子',
    confirmText: '去认证',
    success: (result) => {
      if (result.confirm) wx.navigateTo({ url: '/pages/web-verify/index' });
    },
  });
  return true;
}
function reportObject(objectType, objectId) {
  return new Promise((resolve) =>
    wx.showModal({
      title: '提交举报',
      editable: true,
      placeholderText: '请说明具体问题，运营人员会核查',
      success: (result) => resolve(result.confirm ? String(result.content || '').trim() : ''),
      fail: () => resolve(''),
    })
  ).then(async (reason) => {
    if (!reason) return;
    await api('/api/companion/tickets', 'POST', {
      type: 'REPORT',
      objectType,
      objectId: Number(objectId),
      reason,
    });
    wx.showToast({ title: '已提交运营核查', icon: 'none' });
  });
}
// 仅在主动互动时提示。服务端仍逐次核验身份。
function canInteract(action) {
  const user = getApp().globalData.userInfo;
  if (!user || !user.needStudentVerify) return true;
  wx.showModal({
    title: action + '前，请先认证',
    content: '使用学生邮箱验证码确认身份，无需学校密码。暂时跳过仍可浏览和匹配。',
    confirmText: '去认证',
    cancelText: '暂时跳过',
    success: ({ confirm }) => {
      if (confirm) wx.navigateTo({ url: '/pages/web-verify/index' });
    },
  });
  return false;
}
module.exports = { api, screen, profileView, timestamp, reportObject, canInteract, requireVerify };
