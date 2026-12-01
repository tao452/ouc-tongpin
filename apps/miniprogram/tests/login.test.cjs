const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function loadApp(localDemo, login) {
  let app;
  let removed = 0;
  const codes = [];
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../app.js'), 'utf8'), {
    App: (definition) => {
      app = definition;
    },
    require: (name) =>
      name.includes('request')
        ? {
            request: async (options) => {
              codes.push(options.data.code);
              return { token: 'test-token', userId: 7 };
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
    wx: { login, getStorageSync: () => 'local-buddy-b' },
    console: { error() {}, log() {} },
  });
  return { app, codes, removed: () => removed };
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

test('本地演示模式仍使用显式选择的体验账号', async () => {
  const { app, codes } = loadApp(true, () => assert.fail('不应调用微信登录'));
  await app.login();
  assert.deepEqual(codes, ['local-buddy-b']);
});
