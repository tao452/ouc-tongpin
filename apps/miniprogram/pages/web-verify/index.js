const config = require('../../config');
const { request } = require('../../utils/request.js');
const get = (url) => request({ url, method: 'GET', showLoading: false });

Page({
  data: {
    phase: 'loading', verifyUrl: '', error: '', local: !!config.localDemo,
    email: '', code: '', sent: false, sending: false, busy: false, seconds: 0,
  },
  async onLoad() {
    const app = getApp();
    if (app.loginPromise) await app.loginPromise;
    if (this.closed) return;
    this.user = app.globalData.userInfo;
    if (!this.user) return this.fail('登录未完成，请返回我的页面重试');
    return this.start();
  },
  onHide() {
    this.hidden = true;
    clearTimeout(this.timer);
  },
  onShow() {
    this.hidden = false;
    if (this.data.phase === 'login') this.checkResult();
  },
  onUnload() {
    this.closed = true;
    clearInterval(this.countdown);
    clearTimeout(this.timer);
  },
  active() {
    return !this.closed && this.user && this.user === getApp().globalData.userInfo;
  },
  async start() {
    clearTimeout(this.timer);
    if (!this.active()) return this.back();
    this.setData({ phase: 'loading', error: '', verifyUrl: '' });
    try {
      const status = await get('/api/auth/verify/status');
      if (!this.active()) return;
      if (status && status.verified === true) return this.complete();
      this.setData({ phase: 'email', localInbox: status.localInbox === true });
    } catch (err) {
      if (this.active()) this.fail(err.message || '无法查询认证状态');
    }
  },
  inputEmail(e) {
    const email = e.detail.value.trim().toLowerCase().replace(/@stu[.]ouc[.]edu[.]cn$/, '');
    if (email !== this.data.email) this.setData({ email, sent: false, code: '', error: '' });
  },
  inputCode(e) {
    this.setData({ code: e.detail.value, error: '' });
  },
  async requestCode() {
    if (this.data.seconds || this.data.busy) return;
    const name = this.data.email;
    if (!/^[a-z0-9][a-z0-9._-]{0,63}$/.test(name) || name.includes('..') || name.endsWith('.')) {
      this.setData({ error: '请输入学生邮箱别名，例如 tongpin' });
      wx.showToast({ title: '请先填写邮箱别名', icon: 'none' });
      return;
    }
    return this.submitEmail('send');
  },
  async confirmCode() {
    if (this.data.busy || !this.data.sent) return;
    if (!/^[0-9]{6}$/.test(this.data.code)) {
      this.setData({ error: '请输入邮件中的 6 位验证码' });
      return;
    }
    await this.submitEmail('confirm');
  },
  async submitEmail(action) {
    if (!this.active()) return this.fail('登录状态已变更，请返回后重新进入认证页');
    this.setData({ busy: true, sending: action === 'send', error: '' });
    const data = { email: this.data.email + '@stu.ouc.edu.cn' };
    if (action === 'confirm') data.code = this.data.code;
    try {
      const result = await request({
        url: '/api/auth/verify/email/' + action, method: 'POST', data, showLoading: false,
      });
      if (!this.active()) return;
      if (action === 'confirm' && result && result.verified === true) return this.complete();
      if (action !== 'send' || !result || !result.sent) throw new Error('操作未完成，请重试');
      this.setData({ sent: true, seconds: 60, code: '' });
      clearInterval(this.countdown);
      this.countdown = setInterval(() => {
        const seconds = Math.max(0, this.data.seconds - 1);
        if (!seconds || !this.active()) clearInterval(this.countdown);
        if (this.active()) this.setData({ seconds });
      }, 1000);
    } catch (err) {
      if (this.active()) this.setData({ error: err.message || '操作失败，请重试' });
    } finally {
      if (!this.closed) this.setData({ busy: false, sending: false });
    }
  },
  async loginCampus() {
    if (this.data.busy || config.localDemo) return;
    this.setData({ phase: 'loading', error: '' });
    try {
      const data = await get('/api/auth/verify/url');
      if (!this.active()) return;
      if (!data || !data.verifyUrl) throw new Error('未获取到学校登录地址');
      this.deadline = Date.now() + (Number(data.expiresIn) || 300) * 1000;
      this.setData({ verifyUrl: data.verifyUrl, phase: 'login' });
      this.schedule();
    } catch (err) {
      if (this.active()) this.fail(err.message || '无法发起认证，请稍后重试');
    }
  },
  schedule() {
    clearTimeout(this.timer);
    if (this.active() && !this.hidden && this.data.phase === 'login') {
      this.timer = setTimeout(() => this.checkResult(), 2500);
    }
  },
  async checkResult() {
    if (!this.active() || this.checking || this.data.phase !== 'login') return;
    this.checking = true;
    try {
      const status = await get('/api/auth/verify/status');
      if (!this.active() || this.data.phase !== 'login') return;
      if (status && status.verified === true) return this.complete();
      if (Date.now() >= this.deadline) return this.fail('认证已超时，请重新发起');
      this.schedule();
    } catch {
      if (this.active()) this.fail('暂时无法查询结果，请重试');
    } finally {
      this.checking = false;
    }
  },
  complete() {
    clearTimeout(this.timer);
    clearInterval(this.countdown);
    this.user.needStudentVerify = false;
    this.setData({ phase: 'success', verifyUrl: '', email: '', code: '' });
    wx.setNavigationBarTitle({ title: '认证成功' });
  },
  onWebError() {
    if (this.data.phase === 'login') this.fail('学校登录页加载失败，请检查网络后重试');
  },
  fail(error) {
    clearTimeout(this.timer);
    this.setData({ phase: 'error', verifyUrl: '', error });
  },
  back() {
    if (getCurrentPages().length > 1) wx.navigateBack();
    else wx.switchTab({ url: '/pages/mine/index' });
  },
});
