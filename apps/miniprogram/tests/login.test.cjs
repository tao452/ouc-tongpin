const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function loadApp(localDemo, login, requestError, result = { token: 'test-token', userId: 7 }) {
  let app;
  let removed = 0;
  const codes = [];
  const logs = [];
  const handlers = {};
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../app.js'), 'utf8'), {
    App: (definition) => {
      app = definition;
    },
    require: (name) =>
      name.includes('request')
        ? {
            request: async (options) => {
              codes.push(options.data.code);
              if (requestError) throw requestError;
              return result;
            },
          }
        : name.includes('storage')
          ? {
              setToken() {},
              removeToken() {
                removed++;
              },
            }
          : { localDemo },
    wx: {
      login, getStorageSync: () => 'local-buddy-b',
      onError(callback) { handlers.error = callback; },
      onUnhandledRejection(callback) { handlers.rejection = callback; },
    },
    console: { error: (...args) => logs.push(args), log: (...args) => logs.push(args) },
  });
  return { app, codes, logs, handlers, removed: () => removed };
}

test('真实微信模式使用本人的 code 登录', async () => {
  const { app, codes } = loadApp(false, (options) => options.success({ code: 'real-wechat-code' }));
  await app.login();
  assert.deepEqual(codes, ['real-wechat-code']);
  assert.equal(app.globalData.token, 'test-token');
});

test('微信登录失败清除旧身份，不回退到公共演示账号', async () => {
  const { app, codes, removed } = loadApp(false, (options) =>
    options.fail(new Error('unavailable'))
  );
  app.globalData.token = 'previous-user';
  await app.login();
  assert.deepEqual(codes, []);
  assert.equal(app.globalData.token, '');
  assert.equal(removed(), 1);
  assert.ok(app.globalData.loginError);
});

test('微信未返回 code 时不创建模拟身份', async () => {
  const { app, codes } = loadApp(false, (options) => options.success({}));
  assert.equal(await app.login(), null);
  assert.deepEqual(codes, []);
});

test('切换账号即使收到 HTTP 200 也不能在缺少有效令牌时沿用上一身份', async () => {
  for (const token of [undefined, '', '  ', 123]) {
    const { app, removed } = loadApp(true, null, null, { userId: 8, token });
    app.globalData.token = 'previous-user';
    app.globalData.userInfo = { userId: 7 };
    assert.equal(await app.login(), null);
    assert.equal(removed(), 1);
    assert.equal(app.globalData.token, '');
    assert.equal(app.globalData.userInfo, null);
    assert.ok(app.globalData.loginError);
  }
});

test('本地演示模式仍使用显式选择的体验账号', async () => {
  const { app, codes } = loadApp(true, () => assert.fail('不应调用微信登录'));
  await app.login();
  assert.deepEqual(codes, ['local-buddy-b']);
});

test('微信失败、全局异常与未处理的 Promise 不把原始内容写入控制台', async () => {
  const { app, logs, handlers } = loadApp(false, options => options.fail({ errMsg: 'private-wx' }));
  app.onLaunch();
  await app.loginPromise;
  handlers.error('private-stack');
  handlers.rejection({ reason: { data: { token: 'private-token' } } });
  assert.doesNotMatch(JSON.stringify(logs), /private-/);
  assert.equal(app.globalData.loginReady, true);
  assert.equal(app.globalData.token, '');
});

test('登录接口异常不将服务端返回的私有字段写入日志或全局状态', async () => {
  const failure = { statusCode: 503, data: { openid: 'private-openid' }, message: 'private-login' };
  const { app, logs, removed } = loadApp(true, null, failure);
  assert.equal(await app.login(), null);
  assert.equal(removed(), 1);
  assert.ok(app.globalData.loginError);
  assert.doesNotMatch(JSON.stringify([logs, app.globalData]), /private-/);
});
