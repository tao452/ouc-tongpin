const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
test('消息和信用时间转换为北京时间，跨日正确且不重复偏移本地时间', () => {
  const context = { require: () => ({ request() {} }), module: { exports: {} }, Date };
  vm.runInNewContext(
    fs.readFileSync(path.join(__dirname, '../utils/companion.js'), 'utf8'),
    context
  );
  const { timestamp } = context.module.exports;
  assert.equal(timestamp('2026-12-01T10:31:00.000+00:00'), '2026-12-01 18:31');
  assert.equal(timestamp('2026-12-01T20:31:00.000Z'), '2026-12-02 04:31');
  assert.equal(timestamp('2026-12-01T18:31:00+08:00'), '2026-12-01 18:31');
  assert.equal(timestamp('2026-12-01T18:31:00'), '2026-12-01 18:31');
  assert.equal(timestamp(null), '');
});
function page(name, api, options = {}) {
  let definition;
  const wx = {
    showToast() {},
    switchTab() {},
    navigateTo() {},
    navigateBack() {},
    pageScrollTo() {},
    hideTabBar() {},
    showTabBar() {},
  };
  const context = {
    Page: (d) => {
      definition = d;
    },
    require: () => ({
      api,
      canInteract: options.canInteract || (() => true),
      screen: (d) => {
        definition = d;
      },
      profileView: (profile) => ({
        ...profile,
        initial: (profile.nickname || '同')[0],
        fields: [],
      }),
      reportObject: () => {},
      requireVerify: () => false,
      timestamp: (x) => String(x),
    }),
    wx,
    console,
    Set,
    Date,
    Math,
    setInterval,
    clearInterval,
    setTimeout,
    clearTimeout,
  };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../pages', name), 'utf8'), context);
  definition.data = structuredClone(definition.data);
  definition.setData = function (values, callback) {
    Object.assign(this.data, values);
    if (callback) callback();
  };
    // 模拟微信小程序公共组件
    let componentDefinition;

    vm.runInNewContext(
      fs.readFileSync(
        path.join(
          __dirname,
          '../components/application-sheet/index.js'
        ),
        'utf8'
      ),
      {
        Component: (d) => {
          componentDefinition = d;
        },
        require: () => ({ api }),
        wx,
      }
    );

    const sheet = {
      data: structuredClone(componentDefinition.data),
      ...componentDefinition.methods,

      setData(values) {
        Object.assign(this.data, values);
      },

      triggerEvent(name) {
        if (name === 'close' && definition.onApplyClose) {
          definition.onApplyClose();
        }
      },
    };

    definition.selectComponent = (selector) => {
      assert.equal(selector, '#applicationSheet');
      return sheet;
    };

    return { page: definition, wx, sheet };
}

test('个人画像状态申请和普通申请使用正确的来源与上下文', async () => {
  const calls = [];

  const { page: person, sheet } = page(
    'person/index.js',
    async (url, method, data) => {
      calls.push({ url, method, data });
      return { id: 1 };
    }
  );

  person.id = 7;
  person.data.profile = {
    nickname: '测试同学',
  };

  // 测试临时状态申请
  person.apply({
    currentTarget: {
      dataset: { source: 'STATUS' },
    },
  });

  assert.equal(sheet.data.visible, true);
  assert.equal(sheet.data.sourceLabel, '临时状态');
  assert.equal(calls.length, 0);

  // 编辑留言后发送
  sheet.onContextInput({
    detail: {
      value: '想和你一起打球',
    },
  });

  await sheet.submit();

  assert.equal(calls[0].url, '/api/match/applications');
  assert.equal(calls[0].method, 'POST');
  assert.equal(calls[0].data.source, 'STATUS');
  assert.equal(calls[0].data.targetUserId, 7);
  assert.equal(calls[0].data.context, '想和你一起打球');
  assert.equal(sheet.data.state, 'success');
  assert.equal(sheet.data.sending, false);

  sheet.close();

  // 测试普通画像申请
  person.apply({
    currentTarget: {
      dataset: { source: 'PROFILE' },
    },
  });

  await sheet.submit();

  assert.equal(calls[1].data.source, 'PROFILE');
  assert.equal(
    calls[1].data.context,
    '你好，想和你一起做搭子！'
  );

  assert.equal(sheet.data.state, 'success');
  assert.equal(sheet.data.sending, false);
});

test('个人画像申请失败显示错误并恢复按钮状态', async () => {
  const { page: person, sheet } = page(
    'person/index.js',
    async () => {
      throw new Error('申请接口暂不可用');
    }
  );

  person.id = 7;
  person.data.profile = {
    nickname: '测试同学',
  };

  person.apply({
    currentTarget: {
      dataset: { source: 'STATUS' },
    },
  });

  sheet.onContextInput({
    detail: {
      value: '一起去运动吧',
    },
  });

  await sheet.submit();

  assert.equal(sheet.data.error, '申请接口暂不可用');
  assert.equal(sheet.data.state, 'failed');
  assert.equal(sheet.data.sending, false);
  assert.equal(sheet.data.context, '一起去运动吧');

  sheet.backToEdit();

  assert.equal(sheet.data.state, 'editing');
  assert.equal(sheet.data.context, '一起去运动吧');
});

test('首页原生点击处理按所选偏好匹配并展示结果，重复点击只发送一次', async () => {
  let resolve;
  const calls = [];
  const { page: home, wx } = page('index/index.js', (url, method, data) => {
    calls.push({ url, method, ...data });
    return new Promise((r) => {
      resolve = r;
    });
  });
  let scroll;
  wx.pageScrollTo = (options) => {
    scroll = options.selector;
  };
  home.onSceneTap({ currentTarget: { dataset: { scene: '运动' } } });
  assert.equal(home.data.selected, '运动');
  const first = home.onMatchTap();
  await home.onMatchTap();
  assert.equal(home.data.matching, true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].scene, '运动');
  resolve([{ userId: 3, nickname: '测试同学', score: 90 }]);
  await first;
  assert.equal(home.data.matched, true);
  assert.equal(home.data.matching, false);
  assert.equal(home.data.recommendations[0].score, 90);
  assert.equal(scroll, '#match-results');
  let target;
  wx.navigateTo = (options) => {
    target = options.url;
  };
  home.onProfileTap({ currentTarget: { dataset: { id: 3 } } });
  assert.equal(target, '/pages/person/index?id=3');
});
test('首页匹配失败显示原因并释放按钮，能够再次匹配空结果', async () => {
  let failed = true;
  const { page: home } = page('index/index.js', async () => {
    if (failed) throw new Error('本地接口暂不可用');
    return [];
  });
  await home.onMatchTap();
  assert.equal(home.data.error, '本地接口暂不可用');
  assert.equal(home.data.matching, false);
  assert.equal(home.data.matched, false);
  failed = false;
  await home.onMatchTap();
  assert.equal(home.data.matched, true);
  assert.equal(home.data.error, '');
  assert.equal(home.data.recommendations.length, 0);
});

test('首页申请遇到已匹配或未认证时显示服务端提示，再次申请成功清除错误', async () => {
  const messages = [
    '你们已经是搭子，请直接去消息里对话',
    '请先完成校内身份认证',
  ];

  let attempt = 0;

  const { page: home, sheet } = page(
    'index/index.js',
    async (url, method, body) => {
      assert.equal(url, '/api/match/applications');
      assert.equal(method, 'POST');
      assert.equal(body.source, 'PROFILE');
      assert.equal(body.targetUserId, 9);

      const message = messages[attempt++];

      if (message) {
        throw {
          statusCode: attempt === 1 ? 409 : 403,
          data: { message },
        };
      }

      return { id: 3 };
    }
  );

  const event = {
    currentTarget: {
      dataset: {
        id: '9',
        name: '测试同学',
      },
    },
  };

  // 测试重复申请
  home.onApplyTap(event);

  await sheet.submit();

  assert.equal(sheet.data.error, messages[0]);
  assert.equal(sheet.data.errorStatus, 409);
  assert.equal(sheet.data.state, 'failed');
  assert.equal(sheet.data.sending, false);

  sheet.close();

  // 测试未认证
  home.onApplyTap(event);

  await sheet.submit();

  assert.equal(sheet.data.error, '请先完成学生邮箱认证');
  assert.equal(sheet.data.errorStatus, 403);
  assert.equal(sheet.data.state, 'failed');
  assert.equal(sheet.data.sending, false);

  sheet.close();

  // 测试成功发送
  home.onApplyTap(event);

  await sheet.submit();

  assert.equal(sheet.data.error, '');
  assert.equal(sheet.data.errorStatus, 0);
  assert.equal(sheet.data.state, 'success');
  assert.equal(sheet.data.sending, false);
});

test('匹配期间切换活动，旧结果不能覆盖当前偏好的结果', async () => {
  const pending = [];
  const { page: home } = page(
    'index/index.js',
    () => new Promise((resolve) => pending.push(resolve))
  );
  const first = home.onMatchTap();
  home.onSceneTap({ currentTarget: { dataset: { scene: '学习' } } });
  const second = home.onMatchTap();
  pending[1]([{ userId: 3, score: 70 }]);
  await second;
  pending[0]([{ userId: 4, score: 90 }]);
  await first;
  assert.equal(home.data.selected, '学习');
  assert.equal(home.data.recommendations[0].userId, 3);
});

test('首页推荐对象画像字段全部缺失时仍能展开并显示明确提示', async () => {
  const { page: home } = page(
    'index/index.js',
    async () => [
      {
        userId: 99,
        nickname: '空画像测试用户',
        score: 0,
        reason: '画像信息暂不完整',
        sharedInterests: undefined,
        wantHits: undefined,
        sceneMatchTags: [],
        distanceKm: null,
        tabooHits: undefined,
      },
    ]
  );

  await home.onMatchTap();

  assert.equal(home.data.matched, true);
  assert.equal(home.data.recommendations.length, 1);

  // 验证可以展开
  home.toggleReason({
    currentTarget: {
      dataset: { id: 99 },
    },
  });

  assert.equal(home.data.expandedReasonId, 99);

  // 验证可以收起
  home.toggleReason({
    currentTarget: {
      dataset: { id: 99 },
    },
  });

  assert.equal(home.data.expandedReasonId, null);

  // 检查 WXML 是否包含缺失数据提示
  const wxml = fs.readFileSync(
    path.join(__dirname, '../pages/index/index.wxml'),
    'utf8'
  );

  assert.ok(wxml.includes('暂无数据'));
  assert.ok(wxml.includes('暂无共同标签'));
  assert.ok(wxml.includes('暂无法获取距离'));
  assert.ok(wxml.includes('雷点信息暂无数据'));
});

test('消息超时重试复用请求标识，成功后才清空输入', async () => {
  const calls = [];
  let fail = true;
  const { page: chat } = page('chat/index.js', async (url, method, data) => {
    calls.push({ ...data });
    if (fail) throw new Error('timeout');
    return { id: 1 };
  });
  chat.id = 1;
  chat.refresh = async () => {};
  chat.data.text = '你好';
  await assert.rejects(() => chat.send());
  assert.equal(chat.data.text, '你好');
  fail = false;
  await chat.send();
  assert.equal(calls[0].clientId, calls[1].clientId);
  assert.equal(chat.data.text, '');
});
test('互评被拒或审核服务失败时保留弹窗和草稿，允许修改后再提交', async () => {
  const attempts = [];
  const { page: chat } = page('chat/index.js', async (url, method, data) => {
    attempts.push({ url, method, text: data.text });
    if (attempts.length <= 2) throw { statusCode: attempts.length === 1 ? 422 : 503 };
  });
  chat.id = 7;
  chat.refresh = async () => {};
  chat.openReview();
  chat.data.reviewText = '待修改的合成评价';
  for (const status of [422, 503]) {
    await assert.rejects(chat.submitReview(), e => e.statusCode === status);
    assert.equal(chat.data.reviewOpen, true);
    assert.equal(chat.data.reviewing, false);
    assert.equal(chat.data.reviewText, '待修改的合成评价');
  }
  chat.data.reviewText = '如约到场';
  await chat.submitReview();
  assert.equal(chat.data.reviewOpen, false);
  assert.equal(attempts.length, 3);
  assert.deepEqual(attempts[2], {
    url: '/api/companion/conversations/7/reviews', method: 'POST', text: '如约到场',
  });
});

test('发送中的重复点击不会并发写入消息', async () => {
  let release;
  let calls = 0;
  const { page: chat } = page('chat/index.js', async () => {
    calls++;
    await new Promise((r) => {
      release = r;
    });
  });
  chat.id = 1;
  chat.data.text = '你好';
  chat.refresh = async () => {};
  const sending = chat.send();
  await chat.send();
  assert.equal(calls, 1);
  release();
  await sending;
});
test('发布需求拒绝过去时间且不发送HTTP请求', async () => {
  let calls = 0;
  const { page: publish } = page('plaza/publish/publish.js', async () => {
    calls++;
  });
  Object.assign(publish.data, {
    scene: '学习',
    date: '2000-01-01',
    time: '12:00',
    remark: '一起读书',
  });
  await assert.rejects(() => publish.submit(), /未来/);
  assert.equal(calls, 0);
});
test('服务端失败不会清空发布表单或伪造发布成功', async () => {
  const { page: publish } = page('plaza/publish/publish.js', async () => {
    throw new Error('unavailable');
  });
  Object.assign(publish.data, {
    scene: '学习',
    date: '2099-01-01',
    time: '12:00',
    remark: '一起读书',
  });
  await assert.rejects(() => publish.submit());
  assert.equal(publish.data.remark, '一起读书');
  assert.equal(publish.data.saving, false);
});
test('地图选点回填地址与坐标，发布时随 location 提交', async () => {
  let payload = null;
  const { page: publish, wx } = page('plaza/publish/publish.js', async (url, method, data) => {
    payload = { url, method, data };
  });
  wx.chooseLocation = ({ success }) => success({
    address: '中国海洋大学崂山校区', name: '海大', latitude: 36.16, longitude: 120.5,
  });
  Object.assign(publish.data, {
    scene: '运动', date: '2099-01-01', time: '12:00', remark: '一起打球',
  });
  publish.chooseLocation();
  assert.equal(publish.data.address, '中国海洋大学崂山校区');
  assert.equal(publish.data.lat, 36.16);
  assert.equal(publish.data.lng, 120.5);
  await publish.submit();
  assert.equal(payload.url, '/api/match/needs');
  assert.equal(payload.data.location.address, '中国海洋大学崂山校区');
  assert.equal(payload.data.location.lat, 36.16);
  assert.equal(payload.data.location.lng, 120.5);
});
test('手改地址清除原地图坐标，避免地址与坐标不一致', async () => {
  const { page: publish } = page('plaza/publish/publish.js', async () => {});
  Object.assign(publish.data, {
    address: '老位置', lat: 36.16, lng: 120.5, locationPicked: true,
  });
  publish.input({ currentTarget: { dataset: { field: 'address' } }, detail: { value: '新位置' } });
  assert.equal(publish.data.address, '新位置');
  assert.equal(publish.data.lat, null);
  assert.equal(publish.data.lng, null);
  assert.equal(publish.data.locationPicked, false);
});
test('筛选变更后较旧查询返回不会覆盖最新结果', async () => {
  const pending = [];
  const { page: search } = page(
    'plaza/index.js',
    () => new Promise((resolve) => pending.push(resolve))
  );
  const first = search.load(true);
  search.data.keyword = '图书馆';
  const second = search.load(true);
  pending[1]([{ id: 2, title: '图书馆', description: '学习' }]);
  await second;
  pending[0]([{ id: 1, title: '篮球场' }]);
  await first;
  assert.equal(search.data.items[0].id, 2);
});

test('首页换批遍历 61 人不重复，末批提示看完，主动重开后清空历史', async () => {
  const pool = Array.from({ length: 61 }, (_, i) => ({
    userId: i + 1, score: 95 - i, compatible: true,
  }));
  const { page: home } = page('index/index.js', async (_, method, body) => {
    assert.equal(body.sceneOnly, false);
    return pool.filter((item) => !body.excludeUserIds.includes(item.userId)).slice(0, body.size);
  });
  const seen = new Set();
  for (let i = 0; i < 21; i++) {
    await home.onMatchTap();
    assert.equal(home.data.exhausted, i === 20);
    assert.equal(home.data.recommendations.length, i === 20 ? 1 : 3);
    for (const item of home.data.recommendations) {
      assert.equal(item.score, pool[item.userId - 1].score);
      assert.ok(!seen.has(item.userId));
      seen.add(item.userId);
    }
  }
  assert.equal(seen.size, 61);
  await home.onMatchTap();
  assert.equal(home.data.exhausted, false);
  assert.equal(home.data.recommendations.length, 3);
});

test('活动严格筛选，换批失败不丢历史，切换偏好开启新一轮', async () => {
  const requests = [];
  const { page: home } = page('index/index.js', async (_, method, body) => {
    requests.push(body);
    if (requests.length === 2) throw new Error('网络忙');
    return [1, 2, 3, 4].filter((id) => !body.excludeUserIds.includes(id))
      .map((userId) => ({ userId, score: 80 }));
  });
  const select = (scene) => home.onSceneTap({ currentTarget: { dataset: { scene } } });
  select('运动');
  await home.onMatchTap();
  assert.equal(requests[0].sceneOnly, true);
  select('运动');
  await home.onMatchTap();
  assert.equal(home.data.error, '网络忙');
  await home.onMatchTap();
  assert.deepEqual(requests[1].excludeUserIds, requests[2].excludeUserIds);
  assert.equal(home.data.recommendations.length, 1);
  assert.equal(home.data.exhausted, true);
  select('学习');
  await home.onMatchTap();
  assert.equal(requests[3].excludeUserIds.length, 0);
  assert.equal(home.data.exhausted, false);
});

test('首页未认证时主动拦截搭子申请，不打开弹窗且不发送请求', () => {
  const calls = [];
  const actions = [];
  let hideTabBarCount = 0;

  const { page: home, wx, sheet } = page(
    'index/index.js',
    async (...args) => {
      calls.push(args);
      return { id: 1 };
    },
    {
      canInteract: (action) => {
        actions.push(action);
        return false;
      },
    }
  );

  wx.hideTabBar = () => {
    hideTabBarCount++;
  };

  home.onApplyTap({
    currentTarget: {
      dataset: {
        id: '9',
        name: '测试同学',
      },
    },
  });

  assert.deepEqual(actions, ['申请搭子']);
  assert.equal(sheet.data.visible, false);
  assert.equal(calls.length, 0);
  assert.equal(hideTabBarCount, 0);
});

test('搭子簿按活动分组、保留私有备注且对方注销不白屏', async () => {
  const { page: message } = page('message/index.js', async (url) => {
    if (url === '/api/companion/conversations') return [];
    return [
      { userId: 2, nickname: '球友', note: '周三球场', groupName: '运动', unavailable: false, addedAt: '2026-12-20T10:00:00' },
      { userId: 3, nickname: '自习搭', note: '', groupName: '学习', unavailable: false, addedAt: '2026-12-21T10:00:00' },
      { userId: 4, note: '老朋友', groupName: '美食', unavailable: true, addedAt: '2026-12-19T10:00:00' },
    ];
  });
  await message.load();
  assert.deepEqual(Array.from(message.data.groups, (g) => g.name), ['运动', '学习', '美食']);
  assert.equal(message.data.groups[2].buddies[0].nickname, '已注销同学');
  assert.equal(message.data.groups[2].buddies[0].note, '老朋友');
  assert.equal(message.data.groups[0].buddies[0].noteText, '备注：周三球场');
  message.switchTab({ currentTarget: { dataset: { tab: 'buddies' } } });
  assert.equal(message.data.tab, 'buddies');
});

test('搭子簿备注与分组保存走私有接口，再约带上活动上下文', async () => {
  const calls = [];
  const { page: message, wx } = page('message/index.js', async (url, method, data) => {
    calls.push({ url, method, data });
    if (url === '/api/companion/conversations') return [];
    return [{ userId: 2, nickname: '球友', conversationId: 9, note: '周三球场', groupName: '运动', addedAt: '2026-12-20T10:00:00' }];
  });
  await message.load();
  message.openNote({ currentTarget: { dataset: { userid: '2' } } });
  assert.equal(message.data.editing.userId, 2);
  assert.equal(message.data.editNote, '周三球场');
  message.selectEditGroup({ currentTarget: { dataset: { group: '娱乐' } } });
  message.onNoteInput({ detail: { value: '周末看电影' } });
  await message.saveNote();
  const put = calls.find((c) => c.method === 'PUT');
  assert.equal(put.url, '/api/companion/buddies/2/note');
  assert.equal(put.data.note, '周末看电影');
  assert.equal(put.data.groupName, '娱乐');
  assert.equal(message.data.editing, null);

  let inviteUrl = '';
  wx.navigateTo = (options) => { inviteUrl = options.url; };
  message.reInvite({ currentTarget: { dataset: { id: '9', name: '球友', scene: '运动' } } });
  assert.ok(inviteUrl.includes('scene=' + encodeURIComponent('运动')));

  const { page: reinvite } = page('reinvite/index.js', async () => ({ id: 1 }));
  reinvite.onLoad({ conversationId: '9', nickname: '球友', scene: '学习' });
  assert.equal(reinvite.data.selectedScene, '学习');
});
