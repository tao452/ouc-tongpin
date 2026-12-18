const { request } = require('./utils/request.js');
const { setToken, removeToken } = require('./utils/storage.js');
const config = require('./config');

App({
  onLaunch() {
    // 异常文本和拒绝原因可能包含用户输入、响应体或凭据，只记录事件类型。
    wx.onError(() => {
      console.error('[全局错误]');
    });

    // 记录没有被处理的 Promise 异常
    wx.onUnhandledRejection(() => {
      console.error('[未处理的 Promise 异常]');
    });

    // 保存登录 Promise，供页面等待登录结果
    this.loginPromise = this.login();
  },

  loginAttempt: 0,

  async login() {
    // 换号时立即停用旧身份。微信和接口都可能乱序返回，只有最近一次登录能更新会话。
    const attempt = ++this.loginAttempt;
    removeToken();
    this.globalData.token = '';
    this.globalData.userInfo = null;
    this.globalData.loginError = null;
    this.globalData.loginReady = false;

    try {
      let code;
      if (config.localDemo) {
        code = wx.getStorageSync('localDemoAccount') || 'local-buddy-a';
      } else {
        const result = await new Promise((resolve) => {
          wx.login({ success: resolve, fail: () => resolve(null) });
        });
        if (attempt !== this.loginAttempt) return null;
        if (!result || !result.code) {
          this.globalData.loginError = new Error(
            result ? '微信登录未返回凭证，请重试' : '微信登录失败，请稍后重试'
          );
          return null;
        }
        code = result.code;
      }

      const data = await request({
        url: '/api/auth/login',
        method: 'POST',
        data: { code },
        showLoading: false,
      });
      if (attempt !== this.loginAttempt) return null;
      if (!data || typeof data.token !== 'string' || !data.token.trim()) {
        throw new Error('登录未返回有效凭据');
      }
      setToken(data.token);
      this.globalData.token = data.token;
      this.globalData.userInfo = {
        userId: data.userId,
        isNewUser: data.isNewUser,
        needStudentVerify: data.needStudentVerify,
      };
      return data;
    } catch {
      if (attempt === this.loginAttempt) {
        console.error('登录请求失败');
        this.globalData.loginError = new Error('登录请求失败，请稍后重试');
      }
      return null;
    } finally {
      if (attempt === this.loginAttempt) this.globalData.loginReady = true;
    }
  },

  globalData: {
    token: '',
    userInfo: null,
    loginReady: false,
    loginError: null,
  },
});
