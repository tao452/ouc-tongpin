
const { api, screen } = require('../../utils/companion');
const config = require('../../config');

screen({
  data: {
    all: [],
    items: [],
    keyword: '',

    scenes: ['全部', '运动', '学习', '美食', '娱乐', '散步', '其他'],
    scene: '全部',

    longitude: null,
    latitude: null,

    timeOptions: [
      { label: '不限时间', value: 'ALL' },
      { label: '今天', value: 'TODAY' },
      { label: '明天', value: 'TOMORROW' },
      { label: '本周', value: 'THIS_WEEK' },
      { label: '周末', value: 'WEEKEND' }
    ],
    timeWindow: 'ALL',

    distanceOptions: [
      { label: '不限距离', value: 'ALL' },
      { label: '1km内', value: '1000' },
      { label: '3km内', value: '3000' },
      { label: '5km内', value: '5000' }
    ],
    distanceRange: 'ALL',

    loading: false,
    error: '',
    cursor: 0,
    more: true
  },

  async onShow() {
    await this.load(true);
  },

  // 获取需求列表
  async load(reset = false) {
    if (this.data.loading && !reset) return;

    if (reset) {
      this.generation = (this.generation || 0) + 1;
    }

    const generation = this.generation;

    this.setData({
      loading: true,
      error: ''
    });

    try {
      const params = {
        size: 50,
        cursorId: reset ? 0 : this.data.cursor,
        keyword: this.data.keyword.trim(),
        timeWindow: this.data.timeWindow
      };

      if (this.data.scene !== '全部') {
        params.scene = this.data.scene;
      }

      // 距离筛选统一由后端按坐标计算：未传坐标时后端 distance 为 null，
      // 前端若再按 null 过滤会把所有需求清空，因此两种模式都要带坐标。
      if (this.data.distanceRange !== 'ALL') {
        params.radius = Number(this.data.distanceRange);
        params.myLongitude = this.data.longitude;
        params.myLatitude = this.data.latitude;
      }

      const rows = await api(
        '/api/match/needs/square',
        'POST',
        params
      );

      if (generation !== this.generation) return;

      const all = reset
        ? rows
        : this.data.all.concat(rows);

      // 广场数据来自真实后端，筛选条件已随请求提交给服务端
      const items = all;

      // 仅 Mock 模式需要缓存列表，供详情页读取
      if (config.localDemo && typeof wx.setStorageSync === 'function') {
        wx.setStorageSync('plazaNeeds', all);
      }

      this.setData({
        all,
        items,
        cursor: rows.length
          ? Number(rows[rows.length - 1].id)
          : (reset ? 0 : this.data.cursor),
        more: rows.length === 50
      });

    } catch (error) {
      if (generation === this.generation) {
        this.setData({
          error: '获取需求失败，请稍后重试'
        });
      }
    } finally {
      if (generation === this.generation) {
        this.setData({ loading: false });
      }
    }
  },


  // 上滑加载更多
  onReachBottom() {
    if (this.data.more) {
      return this.load(false);
    }
  },

  onUnload() {
    clearTimeout(this.searchTimer);
  },

  // 关键词搜索
  search(e) {
    const keyword = e.detail.value;

    clearTimeout(this.searchTimer);

    if (keyword.length > 100) {
      this.setData({
        error: '搜索关键词最多100个字符'
      });
      return;
    }

    this.setData({
      keyword,
      error: ''
    });

    this.searchTimer = setTimeout(() => {
      this.load(true);
    }, 300);
  },

  // 活动类型筛选
  select(e) {
    clearTimeout(this.searchTimer);

    this.setData({
      scene: e.currentTarget.dataset.scene
    }, () => {
      this.load(true);
    });
  },

  // 活动时间筛选
  selectTime(e) {
    clearTimeout(this.searchTimer);

    this.setData({
      timeWindow: e.currentTarget.dataset.value
    }, () => {
      this.load(true);
    });
  },

  // 活动距离筛选
  selectDistance(e) {
    const value = e.currentTarget.dataset.value;

    clearTimeout(this.searchTimer);

    // 不限距离
    if (value === 'ALL') {
      this.setData({
        distanceRange: 'ALL',
        error: ''
      }, () => {
        this.load(true);
      });
      return;
    }

    // 两种模式都需要用户当前位置：列表来自真实后端，
    // 不传坐标时后端 distance 为 null，前端会误把全部需求筛掉。
    wx.getLocation({
      type: 'gcj02',

      success: (res) => {

        this.setData({
          distanceRange: value,
          longitude: res.longitude,
          latitude: res.latitude,
          error: ''
        }, () => {
          this.load(true);
        });
      },

      fail: () => {
        this.setData({
          error: '无法获取定位，请授权位置权限后再筛选距离'
        });
      }
    });
  },

  // 查看需求详情
  detail(e) {
    const id = e.currentTarget.dataset.id;
    const distance = e.currentTarget.dataset.distance;

    wx.navigateTo({
      url: '/pages/plaza/detail/detail?id=' + id +
        (distance !== undefined && distance !== null && distance !== ''
          ? '&distance=' + encodeURIComponent(distance)
          : '')
    });
  },

  // 去匹配
  match() {
    wx.switchTab({
      url: '/pages/index/index'
    });
  },

  // 发布需求
  publish() {
    wx.switchTab({
      url: '/pages/plaza/publish/publish'
    });
  }
});
