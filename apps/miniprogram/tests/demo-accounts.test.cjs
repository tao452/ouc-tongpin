const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const config = require('../config');

function makePage(currentCode, loginResult = { token: 't', userId: 80 }) {
  let page;
  const Page = (definition) => { page = definition; };
  const stored = [];
  const relaunches = [];
  const toasts = [];
  let modalContent = '';
  let loginCalls = 0;
  const wx = {
    getStorageSync: () => currentCode,
    setStorageSync: (key, value) => stored.push([key, value]),
    showToast: ({ title }) => toasts.push(title),
    showModal: (options) => options.success({ confirm: true, content: modalContent }),
    reLaunch: (options) => relaunches.push(options.url),
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../pages/demo-accounts/index.js'), 'utf8'), {
    require: (name) => name.includes('config') ? config : {
      screen: (definition) => { Page(definition); return definition; },
    },
    wx,
    getApp: () => ({ loginPromise: null, login: async () => { loginCalls++; return loginResult; } }),
  });
  page.setData = (values) => Object.assign(page.data, values);
  return {
    page, stored, relaunches, toasts,
    setModalContent: (value) => { modalContent = value; },
    getCalls: () => loginCalls,
  };
}

test('体验账号页列出全部预置同学并标记当前身份', () => {
  const { page } = makePage('local-buddy-g');
  page.onLoad();
  assert.equal(page.data.accounts.length, 14);
  assert.equal(page.data.currentCode, 'local-buddy-g');
  assert.deepEqual(page.data.accounts.filter((a) => a.current).map((a) => a.code), ['local-buddy-g']);
});

test('点选预置同学会写入 code、重新登录并回到首页', async () => {
  const { page, stored, relaunches, getCalls } = makePage('local-buddy-a');
  page.onLoad();
  await page.choose({ currentTarget: { dataset: { code: 'local-buddy-i' } } });
  assert.deepEqual(stored, [['localDemoAccount', 'local-buddy-i']]);
  assert.equal(getCalls(), 1);
  assert.deepEqual(relaunches, ['/pages/index/index']);
});

test('自定义 code 支持切换到未预置账号，空输入不切换', async () => {
  const { page, stored, toasts, setModalContent } = makePage('local-buddy-a');
  page.onLoad();
  setModalContent('   ');
  page.custom();
  assert.equal(stored.length, 0);
  assert.equal(toasts.length, 1);

  setModalContent('local-buddy-demo-01');
  await page.custom();
  assert.deepEqual(stored, [['localDemoAccount', 'local-buddy-demo-01']]);
});

test('登录失败时不跳转，保留原体验账号', async () => {
  const { page, relaunches, toasts } = makePage('local-buddy-a', null);
  page.onLoad();
  await page.choose({ currentTarget: { dataset: { code: 'local-buddy-b' } } });
  assert.equal(relaunches.length, 0);
  assert.ok(toasts.some((t) => t.includes('登录失败')));
});
