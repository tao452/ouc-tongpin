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

  login() {
    if (config.localDemo)
      return this.signIn(wx.getStorageSync('localDemoAccount') || 'local-buddy-a');
    return new Promise((resolve) => {
      wx.login({
        success: (res) => {
          if (!res.code) {
            this.loginFailed(new Error('微信登录未返回凭证，请重试'));
            resolve(null);
            return;
          }
          this.signIn(res.code).then(resolve);
        },

        fail: () => {
          console.error('wx.login 调用失败');
          this.loginFailed(new Error('微信登录失败，请稍后重试'));
          resolve(null);
        },
      });
    });
  },

  loginFailed(error) {
    removeToken();
    this.globalData.token = '';
    this.globalData.userInfo = null;
    this.globalData.loginError = error;
    this.globalData.loginReady = true;
  },

  signIn(code) {
    return request({
      url: '/api/auth/login',
      method: 'POST',
      data: { code },
      showLoading: false,
    })
      .then((data) => {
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

        this.globalData.loginError = null;

        console.log('登录接口调用成功');
        return data;
      })
      .catch(() => {
        console.error('登录请求失败');
        this.loginFailed(new Error('登录请求失败，请稍后重试'));
        return null;
      })
      .finally(() => {
        this.globalData.loginReady = true;
      });
  },

  globalData: {
    token: '',
    userInfo: null,
    loginReady: false,
    loginError: null,
  },
});
