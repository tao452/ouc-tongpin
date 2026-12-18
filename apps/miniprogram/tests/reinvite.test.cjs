const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

// 只替换传输层，保留实际的登录检查、接口解包和页面错误处理。
function invitation(request, conversationId = '42') {
  let page;
  const toasts = [];
  const wx = { showToast: ({ title }) => toasts.push(title) };
  const load = (file) => fs.readFileSync(path.join(__dirname, '..', file), 'utf8');
  const helpers = { exports: {} };
  vm.runInNewContext(load('utils/companion.js'), {
    module: helpers,
    require: () => ({ request }),
    getApp: () => ({ globalData: { token: 'test' } }),
    Page: (definition) => { page = definition; },
    wx,
  });
  vm.runInNewContext(load('pages/reinvite/index.js'), { require: () => helpers.exports, wx });
  page.setData = (values) => Object.assign(page.data, values);
  page.onLoad({ conversationId, nickname: encodeURIComponent('同学 A&B') });
  const input = (value) => page.onContentInput({ detail: { value } });
  const select = (scene) => page.selectScene({ currentTarget: { dataset: { scene } } });
  return { page, input, select, toasts };
}

test('再约审核拒绝和服务故障保留草稿，同文重试复用标识，改文后才生成新标识', async () => {
  const calls = [];
  const errors = ['内容未通过安全检查', 'AI 审核暂不可用，内容未提交，请稍后重试'];
  const { page, input, select } = invitation(async (options) => {
    calls.push(options);
    const message = errors[calls.length - 1];
    if (message) throw { statusCode: calls.length === 1 ? 422 : 503, data: { message } };
    return { code: 200, data: { id: 51 } };
  });
  select('学习');
  input('  周末一起复习  ');
  for (const message of errors) {
    await page.sendInvitation();
    assert.equal(page.data.error, message);
    assert.equal(page.data.content, '  周末一起复习  ');
    assert.equal(page.data.sending, false);
    assert.equal(page.data.sent, false);
  }
  assert.equal(calls[0].url, '/api/companion/conversations/42/messages');
  assert.equal(calls[0].method, 'POST');
  assert.equal(calls[0].data.text, '【再约邀请】活动：学习\n周末一起复习');
  assert.equal(calls[0].data.clientId, calls[1].data.clientId);
  input('周六下午图书馆见');
  await page.sendInvitation();
  assert.notEqual(calls[2].data.clientId, calls[1].data.clientId);
  assert.equal(page.data.sent, true);
  assert.equal(page.data.error, '');
  await page.sendInvitation();
  assert.equal(calls.length, 3);
});

test('再约发送中锁定本次活动和正文，连点只发一条', async () => {
  let finish;
  let calls = 0;
  const { page, input, select } = invitation(() => {
    calls++;
    return new Promise((resolve) => { finish = resolve; });
  });
  input('周日打球');
  const sending = page.sendInvitation();
  select('娱乐');
  input('周日看电影');
  await page.sendInvitation();
  assert.equal(page.data.selectedScene, '运动');
  assert.equal(page.data.content, '周日打球');
  assert.equal(page.data.sent, false);
  assert.equal(calls, 1);
  finish({ code: 200, data: { id: 52 } });
  await sending;
  assert.equal(page.data.sent, true);
});

test('再约未收到有效消息编号时不展示成功，重试沿用原标识', async () => {
  const ids = [];
  const { page } = invitation(async ({ data }) => {
    ids.push(data.clientId);
    return { code: 200, data: ids.length === 1 ? null : { id: 54 } };
  });
  await page.sendInvitation();
  assert.equal(page.data.sent, false);
  assert.match(page.data.error, /重试/);
  await page.sendInvitation();
  assert.equal(page.data.sent, true);
  assert.equal(ids[0], ids[1]);
});

test('无效会话、空白和超长邀请均不请求接口，正文按服务端字符数校验', async () => {
  const calls = [];
  const send = async ({ data }) => {
    calls.push(data.text);
    return { code: 200, data: { id: 53 } };
  };
  const invalid = invitation(send, '0');
  await invalid.page.sendInvitation();
  assert.match(invalid.page.data.error, /无效/);
  const { page, input, toasts } = invitation(send);
  input('   ');
  await page.sendInvitation();
  input('字'.repeat(500));
  await page.sendInvitation();
  assert.equal(calls.length, 0);
  assert.equal(toasts.length, 2);
  input('🏀'.repeat(300));
  await page.sendInvitation();
  assert.equal(calls.length, 1);
});
