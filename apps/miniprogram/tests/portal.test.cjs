const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function load(localDemo) {
  let page;
  const user = { needStudentVerify: true };
  const app = { globalData: { userInfo: user } };
  const response = { verified: false };
  const calls = [];
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../pages/web-verify/index.js'), 'utf8'), {
    Page: (p) => { page = p; },
    getApp: () => app,
    setTimeout: () => 1,
    clearTimeout() {},
    setInterval: () => 1,
    clearInterval() {},
    wx: { setNavigationBarTitle() {}, showToast() {} },
    require: (name) => name.endsWith('config') ? { localDemo } : {
      request: async ({ url, data }) => {
        if (url.endsWith('/send')) { calls.push(url); return { sent: true }; }
        if (url.endsWith('/confirm')) return { verified: data.code === '012345' };
        calls.push(url);
        return url.endsWith('/status') ? response : { verifyUrl: 'https://example.org/registered-service' };
      },
    },
  });
  page.setData = (patch) => Object.assign(page.data, patch);
  return { page, calls, user, app, response };
}

test('校园邮箱先发送验证码，只有提交正确验证码后才更新账号', async () => {
  const { page, user } = load(true);
  await page.onLoad();
  assert.equal(page.data.phase, 'email');
  page.inputEmail({ detail: { value: 'demo@invalid.test' } });
  await page.requestCode();
  assert.equal(page.data.sent, false);
  page.inputEmail({ detail: { value: 'Demo@stu.ouc.edu.cn' } });
  assert.equal(page.data.email, 'demo');
  await page.requestCode();
  assert.equal(page.data.seconds, 60);
  page.inputCode({ detail: { value: '123456' } });
  await page.confirmCode();
  assert.equal(user.needStudentVerify, true);
  page.inputCode({ detail: { value: '012345' } });
  await page.confirmCode();
  assert.equal(page.data.phase, 'success');
  assert.equal(user.needStudentVerify, false);
  assert.equal(page.data.code, '');
});

test('后端核验通过才关闭登录页并展示认证成功', async () => {
  const { page, user, response } = load(false);
  await page.onLoad();
  await page.loginCampus();
  await page.checkResult();
  assert.equal(page.data.phase, 'login');
  assert.equal(user.needStudentVerify, true);
  response.verified = true;
  await page.checkResult();
  assert.equal(page.data.phase, 'success');
  assert.equal(page.data.verifyUrl, '');
  assert.equal(user.needStudentVerify, false);
});

test('换号或退出后旧认证结果不生效', async () => {
  for (const exit of [false, true]) {
    const { page, app, user, response } = load(false);
    await page.onLoad();
    await page.loginCampus();
    response.verified = true;
    const pending = page.checkResult();
    if (exit) page.onUnload();
    else app.globalData.userInfo = { needStudentVerify: true };
    await pending;
    assert.equal(user.needStudentVerify, true);
    assert.equal(app.globalData.userInfo.needStudentVerify, true);
  }
});

test('获取验证码按钮绑定到发送方法，空输入给出提示，连点与倒计时不重复发送', async () => {
  const { page, calls } = load(true);
  const markup = fs.readFileSync(path.join(__dirname, '../pages/web-verify/index.wxml'), 'utf8');
  const handler = markup.match(/<view class="send [^]*?catchtap="(\w+)"/)[1];
  await page.onLoad();
  await page[handler]();
  assert.match(page.data.error, /邮箱别名/);
  page.inputEmail({ detail: { value: 'demo' } });
  const first = page[handler]();
  assert.equal(page.data.sending, true);
  await page[handler]();
  await first;
  await page[handler]();
  assert.equal(page.data.sending, false);
  assert.equal(calls.filter((url) => url.endsWith('/send')).length, 1);
});
