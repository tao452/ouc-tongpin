const { api, screen } = require('../../utils/companion');
screen({
  data: {
    all: [],
    items: [],
    keyword: '',
    scenes: ['全部', '运动', '学习', '美食', '娱乐', '散步', '其他'],
    scene: '全部',
    loading: false,
    error: '',
    cursor: 0,
    more: true,
  },
  async onShow() {
    await this.load(true);
  },
  async load(reset = false) {
    if (this.data.loading && !reset) return;
    if (reset) this.generation = (this.generation || 0) + 1;
    const generation = this.generation;
    this.setData({ loading: true, error: '' });
    try {
      const rows = await api('/api/match/needs/square', 'POST', {
        size: 50,
        cursorId: reset ? 0 : this.data.cursor,
        keyword: this.data.keyword,
        scene: this.data.scene === '全部' ? null : this.data.scene,
      });
      if (generation !== this.generation) return;
      const all = reset ? rows : this.data.all.concat(rows);
      this.setData({
        all,
        cursor: rows.length ? Number(rows[rows.length - 1].id) : this.data.cursor,
        more: rows.length === 50,
      });
      this.filter();
    } finally {
      if (generation === this.generation) this.setData({ loading: false });
    }
  },
  onReachBottom() {
    if (this.data.more) return this.load(false);
  },
  onUnload() {
    clearTimeout(this.searchTimer);
  },
  search(e) {
    this.setData({ keyword: e.detail.value });
    clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(() => this.load(true), 300);
  },
  select(e) {
    this.setData({ scene: e.currentTarget.dataset.scene });
    return this.load(true);
  },
  filter() {
    const q = this.data.keyword.trim().toLowerCase();
    this.setData({
      items: this.data.all.filter(
        (n) =>
          (this.data.scene === '全部' || String(n.scene).includes(this.data.scene)) &&
          (!q || [n.title, n.description, n.scene, n.location].join(' ').toLowerCase().includes(q))
      ),
    });
  },
  detail(e) {
    wx.navigateTo({ url: '/pages/plaza/detail/detail?id=' + e.currentTarget.dataset.id });
  },
  match() {
    wx.switchTab({ url: '/pages/index/index' });
  },
  publish() {
    wx.switchTab({ url: '/pages/plaza/publish/publish' });
  },
});
