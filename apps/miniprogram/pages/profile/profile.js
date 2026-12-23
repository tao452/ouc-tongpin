const { api, screen } = require('../../utils/companion');
const { validateProfile, buildPayload } = require('../../utils/profile');
const choices = ['羽毛球', '篮球', '跑步', '自习', '阅读', '电影', '美食', '摄影'];
function tags(text) {
  return text.split(/[,，、]/).map((x) => x.trim()).filter(Boolean);
}
function chips(values) {
  return choices.map((name) => ({ name, selected: values.includes(name) }));
}
screen({
  data: {
    nickname: '',
    ready: false,
    alias: '',
    chips: [],
    bio: '',
    interestTags: '',
    tabooTags: '',
    wantTags: '',
    saving: false,
    error: '',
  },
  async onLoad() {
    const me = await api('/api/companion/me');
    this.original = me;
    this.setData({
      ready: true,
      alias: /^海大同学 [0-9]{4}$/.test(me.nickname) ? me.nickname : '海大同学 ' + (1000 + Math.floor(Math.random() * 9000)),
      nickname: me.nickname === '新用户' ? '' : me.nickname || '',
      chips: chips(me.interestTags || []),
      bio: me.bio || '',
      interestTags: (me.interestTags || []).join('、'),
      tabooTags: (me.tabooTags || []).join('、'),
      wantTags: (me.wantTags || []).join('、'),
    });
  },
  input(e) {
    const key = e.currentTarget.dataset.field;
    const patch = { [key]: e.detail.value };
    if (key === 'interestTags') patch.chips = chips(tags(e.detail.value));
    this.setData(patch);
  },
  skip() {
    wx.navigateBack();
  },
  toggle(e) {
    const name = e.currentTarget.dataset.name;
    const values = new Set(tags(this.data.interestTags));
    if (values.has(name)) values.delete(name);
    else if (values.size < 8) values.add(name);
    else return wx.showToast({ title: '最多选择 8 个兴趣', icon: 'none' });
    this.setData({ interestTags: [...values].join('、'), chips: chips([...values]) });
  },
  async save() {
    if (!this.data.ready || this.data.saving) return;
    const values = { ...this.original, nickname: this.data.nickname.trim() || this.data.alias, bio: this.data.bio };
    for (const field of ['interestTags', 'tabooTags', 'wantTags'])
      values[field] = tags(this.data[field]);
    const validation = validateProfile(values);
    if (!validation.valid) throw new Error(validation.errors[0]);
    this.setData({ saving: true });
    try {
      await api('/api/user/profile', 'PUT', buildPayload(validation.profile));
      wx.showToast({ title: '资料已保存' });
      wx.navigateBack();
    } finally {
      this.setData({ saving: false });
    }
  },
});
