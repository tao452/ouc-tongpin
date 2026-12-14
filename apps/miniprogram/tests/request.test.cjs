const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const vm = require('node:vm');

function harness() {
  const calls = { requests: [], show: 0, hide: 0, toasts: 0, logs: [], titles: [] };
  const storage = new Map();
  const wx = {
    request: options => calls.requests.push(options),
    showLoading: () => calls.show++, hideLoading: () => calls.hide++,
    showToast: ({ title }) => { calls.toasts++; calls.titles.push(title); },
    setStorageSync: (key, value) => storage.set(key, value),
    getStorageSync: key => storage.get(key), removeStorageSync: key => storage.delete(key),
  };
  function load(file, dependencies = {}) {
    const module = { exports: {} };
    vm.runInNewContext(readFileSync(resolve(__dirname, '..', file), 'utf8'), {
      module, wx, require: name => {
        assert.ok(name in dependencies, `Unexpected import: ${name}`);
        return dependencies[name];
      }, console: { error: (...args) => calls.logs.push(args) },
    }, { filename: file });
    return module.exports;
  }
  const tokens = load('utils/storage.js');
  const { request } = load('utils/request.js', {
    './storage.js': tokens, '../config.js': { baseURL: 'https://test.invalid' },
  });
  return { calls, tokens, request };
}

test('token 可以保存、读取和移除，空值不会覆盖已有 token', () => {
  const { tokens } = harness();
  assert.equal(tokens.getToken(), '');
  tokens.setToken('synthetic-token');
  tokens.setToken('');
  assert.equal(tokens.getToken(), 'synthetic-token');
  tokens.removeToken();
  assert.equal(tokens.getToken(), '');
});

test('请求携带 token、方法和数据，成功后关闭 loading', async () => {
  const { calls, tokens, request } = harness();
  tokens.setToken('synthetic-token');
  const pending = request({ url: '/checkins', method: 'post', data: { intensity: 3 } });
  const sent = calls.requests[0];
  assert.equal(sent.url, 'https://test.invalid/checkins');
  assert.equal(sent.method, 'POST');
  assert.equal(sent.header.Authorization, 'Bearer synthetic-token');
  assert.equal(sent.data.intensity, 3);
  sent.success({ statusCode: 201, data: { id: 1 } });
  assert.equal((await pending).id, 1);
  assert.equal(calls.show, 1);
  assert.equal(calls.hide, 1);
});

test('无 token 时不附加 Authorization', async () => {
  const { calls, request } = harness();
  const pending = request({ url: '/public', showLoading: false });
  assert.equal('Authorization' in calls.requests[0].header, false);
  calls.requests[0].success({ statusCode: 200, data: {} });
  await pending;
  assert.equal(calls.show + calls.hide, 0);
});

test('切换账号时登录不附带旧身份，业务请求使用新身份', async () => {
  const { calls, tokens, request } = harness();
  tokens.setToken('previous-session');
  const login = request({ url: '/api/auth/login', method: 'POST', data: { code: 'local-buddy-b' } });
  assert.equal('Authorization' in calls.requests[0].header, false);
  calls.requests[0].success({ statusCode: 200, data: { token: 'next-session' } });
  tokens.setToken((await login).token);
  const profile = request({ url: '/api/companion/me' });
  assert.equal(calls.requests[1].header.Authorization, 'Bearer next-session');
  calls.requests[1].success({ statusCode: 200, data: {} });
  await profile;
});

test('审核拒绝和不可用均提示用户且不重发，日志不包含响应和提交内容', async () => {
  for (const [statusCode, message] of [[422, '内容未通过安全检查'], [503, '审核暂不可用']]) {
    const { calls, request } = harness();
    const pending = request({
      url: '/api/companion/status', method: 'PUT', data: { text: 'private-draft' },
    });
    calls.requests[0].success({
      statusCode, data: { message, details: { text: 'private-draft', openid: 'private-id' } },
    });
    await assert.rejects(pending, e => e.statusCode === statusCode && e.message === message);
    assert.deepEqual(calls.titles, [message]);
    assert.equal(calls.requests.length, 1);
    assert.doesNotMatch(JSON.stringify(calls.logs), /private-|openid|审核|安全检查/);
  }
});

test('网络异常日志不输出微信的原始异常、请求头或查询参数', async () => {
  const { calls, request } = harness();
  const pending = request({ url: '/profile?ref=private-ref', retry: 0 });
  calls.requests[0].fail({ errMsg: 'private-detail', header: { Authorization: 'Bearer private-id' } });
  await assert.rejects(pending, e => e.message.includes('网络连接失败'));
  assert.doesNotMatch(JSON.stringify(calls.logs), /private-|Authorization|Bearer/);
});

test('GET 网络失败只重试一次，最终失败关闭 loading 并提示', async () => {
  const { calls, request } = harness();
  const pending = request({ url: '/checkins' });
  calls.requests[0].fail({ errMsg: 'network' });
  assert.equal(calls.requests.length, 2);
  calls.requests[1].fail({ errMsg: 'network' });
  await assert.rejects(pending, err => err.message.includes('网络连接失败'));
  assert.equal(calls.requests.length, 2);
  assert.equal(calls.hide, 1);
  assert.equal(calls.toasts, 1);
});

test('POST 网络失败不自动重试，避免重复写入', async () => {
  const { calls, request } = harness();
  const pending = request({ url: '/checkins', method: 'POST' });
  calls.requests[0].fail({ errMsg: 'timeout' });
  await assert.rejects(pending);
  assert.equal(calls.requests.length, 1);
  assert.equal(calls.hide, 1);
});

test('HTTP 401 保留错误状态，不按成功响应处理或重试', async () => {
  const { calls, request } = harness();
  const pending = request({ url: '/private' });
  calls.requests[0].success({ statusCode: 401, data: { code: 'UNAUTHORIZED' } });
  await assert.rejects(pending, err => err.statusCode === 401 && err.data.code === 'UNAUTHORIZED');
  assert.equal(calls.requests.length, 1);
  assert.equal(calls.hide, 1);
});

test('并发请求全部结束后只关闭一次 loading', async () => {
  const { calls, request } = harness();
  const first = request({ url: '/first' });
  const second = request({ url: '/second' });
  assert.equal(calls.show, 1);
  calls.requests[0].success({ statusCode: 200, data: {} });
  await first;
  assert.equal(calls.hide, 0);
  calls.requests[1].success({ statusCode: 200, data: {} });
  await second;
  assert.equal(calls.hide, 1);
});
