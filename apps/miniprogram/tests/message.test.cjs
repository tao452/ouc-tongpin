const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

// 只替换传输层，验证消息页「最近对话」与「我的搭子」两个独立数据源及加/删搭子交互。
function messagePage(handler) {
  let page;
  const calls = [];
  const toasts = [];
  const navigations = [];
  const modals = [];
  const wx = {
    showToast: ({ title }) => toasts.push(title),
    showModal: (options) => {
      modals.push(options);
      options.success({ confirm: options.confirm !== false });
    },
    navigateTo: (options) => navigations.push(options.url),
    switchTab: () => {},
  };
  const load = (file) => fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
  const helpers = { exports: {} };
  const request = async (options) => {
    calls.push(options);
    return handler(options);
  };
  vm.runInNewContext(load('utils/companion.js'), {
    module: helpers,
    require: () => ({ request }),
    getApp: () => ({ globalData: { token: 'test' } }),
    Page: (definition) => { page = definition; },
    wx,
  });
  vm.runInNewContext(load('pages/message/index.js'), { require: () => helpers.exports, wx, encodeURIComponent });
  page.setData = (values) => Object.assign(page.data, values);
  return { page, calls, toasts, navigations, modals };
}

const conversations = [
  { id: 11, counterpart: { userId: 2, nickname: '小林' }, lastMessage: '周末见' },
  { id: 12, counterpart: { userId: 3, nickname: '小陈' }, lastMessage: '你好' },
];
const buddies = [
  { id: 91, userId: 2, nickname: '小林', verified: true, credit: { score: 86 },
    interestTags: ['篮球'], wantTags: ['运动搭子'], conversationId: 11, addedAt: '2026-12-23T10:00:00' },
];

test('最近对话与我的搭子分别取数，并正确标记已添加状态', async () => {
  const { page, calls } = messagePage(async (options) => {
    if (options.url === '/api/companion/conversations') return { code: 200, data: conversations };
    if (options.url === '/api/companion/buddies') return { code: 200, data: buddies };
    throw new Error('unexpected ' + options.url);
  });
  await page.load();
  assert.deepEqual(calls.map((c) => c.url).sort(),
    ['/api/companion/buddies', '/api/companion/conversations']);
  assert.equal(page.data.items.length, 2);
  assert.equal(page.data.items[0].isBuddy, true);
  assert.equal(page.data.items[1].isBuddy, false);
  assert.equal(page.data.buddies.length, 1);
  assert.equal(page.data.buddies[0].conversationId, 11);
  assert.equal(page.data.buddies[0].credit, 86);
  assert.match(page.data.buddies[0].tagText, /篮球/);
});

test('从最近对话添加搭子走 POST，并按会话 id 校验', async () => {
  let added = 0;
  const { page, calls, toasts } = messagePage(async (options) => {
    if (options.url === '/api/companion/buddies' && options.method === 'POST') {
      added++;
      return { code: 200, data: { userId: 3 } };
    }
    if (options.url === '/api/companion/conversations') return { code: 200, data: conversations };
    if (options.url === '/api/companion/buddies') return { code: 200, data: added ? buddies.concat({ id: 92, userId: 3, nickname: '小陈', conversationId: 12 }) : buddies };
    throw new Error('unexpected ' + options.url);
  });
  await page.load();
  await page.addBuddy({ currentTarget: { dataset: { id: 12 } } });
  assert.equal(added, 1);
  assert.equal(calls[2].method, 'POST');
  assert.equal(calls[2].data.conversationId, 12);
  assert.equal(toasts[0], '已添加为搭子');
  assert.equal(page.data.items[1].isBuddy, true);
});

test('删除搭子前二次确认，确认后只删关系且刷新两个列表', async () => {
  let removed = false;
  const { page, calls, modals, toasts } = messagePage(async (options) => {
    if (options.url === '/api/companion/buddies/2' && options.method === 'DELETE') {
      removed = true;
      return { code: 200, data: null };
    }
    if (options.url === '/api/companion/conversations') return { code: 200, data: conversations };
    if (options.url === '/api/companion/buddies') return { code: 200, data: removed ? [] : buddies };
    throw new Error('unexpected ' + options.url);
  });
  await page.load();
  assert.equal(modals.length, 0);
  await page.removeBuddy({ currentTarget: { dataset: { userid: 2, name: '小林' } } });
  assert.match(modals[0].content, /聊天记录会保留/);
  assert.equal(removed, true);
  assert.equal(calls.find((c) => c.method === 'DELETE').url, '/api/companion/buddies/2');
  assert.equal(toasts[0], '已删除搭子');
  assert.equal(page.data.buddies.length, 0);
  assert.equal(page.data.items.length, 2, '最近对话保留');
  assert.equal(page.data.items[0].isBuddy, false);
});

test('取消二次确认不会请求删除接口', async () => {
  let page;
  let deleted = 0;
  const wx = {
    showToast: () => {},
    showModal: (options) => options.success({ confirm: false }),
    navigateTo: () => {},
    switchTab: () => {},
  };
  const load = (file) => fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
  const helpers = { exports: {} };
  const request = async (options) => {
    if (options.method === 'DELETE') deleted++;
    if (options.url === '/api/companion/conversations') return { code: 200, data: conversations };
    return { code: 200, data: buddies };
  };
  vm.runInNewContext(load('utils/companion.js'), {
    module: helpers, require: () => ({ request }),
    getApp: () => ({ globalData: { token: 'test' } }),
    Page: (definition) => { page = definition; }, wx,
  });
  vm.runInNewContext(load('pages/message/index.js'), { require: () => helpers.exports, wx, encodeURIComponent });
  page.setData = (values) => Object.assign(page.data, values);
  await page.load();
  await page.removeBuddy({ currentTarget: { dataset: { userid: 2, name: '小林' } } });
  assert.equal(deleted, 0);
});

test('搭子卡片无会话时不跳转聊天页', () => {
  const { page, navigations, toasts } = messagePage(async () => ({ code: 200, data: [] }));
  page.open({ currentTarget: { dataset: { id: '' } } });
  assert.equal(navigations.length, 0);
  assert.match(toasts[0], /先发消息/);
});
