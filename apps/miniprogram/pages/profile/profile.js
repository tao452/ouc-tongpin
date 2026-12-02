const { api, screen } = require('../../utils/companion');
const { validateProfile, buildPayload } = require('../../utils/profile');
screen({
  data: {
    nickname: '',
    bio: '',
    interestTags: '',
    tabooTags: '',
    wantTags: '',
    skillTags: '',
    saving: false,
    error: '',
  },
  async onLoad() {
    const me = await api('/api/companion/me');
    this.original = me;
    this.setData({
      nickname: me.nickname || '',
      bio: me.bio || '',
      interestTags: (me.interestTags || []).join('、'),
      tabooTags: (me.tabooTags || []).join('、'),
      wantTags: (me.wantTags || []).join('、'),
      skillTags: (me.skillTags || []).join('、'),
    });
  },
  input(e) {
    this.setData({ [e.currentTarget.dataset.field]: e.detail.value });
  },
  async save() {
    if (this.data.saving) return;
    const values = { ...this.original, nickname: this.data.nickname, bio: this.data.bio };
    for (const field of ['interestTags', 'skillTags', 'tabooTags', 'wantTags'])
      values[field] = this.data[field]
        .split(/[,，、]/)
        .map((x) => x.trim())
        .filter(Boolean);
    const validation = validateProfile(values);
    if (!validation.valid) throw new Error(validation.errors[0]);
    this.setData({ saving: true });
    try {
      const saved = await api('/api/user/profile', 'PUT', buildPayload(validation.profile));
      wx.setStorageSync('profile', saved);
      wx.showToast({ title: '资料已保存' });
      wx.navigateBack();
    } finally {
      this.setData({ saving: false });
    }
  },
});
