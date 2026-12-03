
const { api, screen } = require('../../utils/companion');
const config = require('../../config');

// 解析活动日期
function getActivityDate(value) {
  if (!value) return null;

  const match = String(value).match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (!match) return null;

  return new Date(
    Number(match[1]),
    Number(match[2]) - 1,
    Number(match[3])
  );
}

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

      // 真实接口模式：由后端执行距离筛选
      if (!config.localDemo && this.data.distanceRange !== 'ALL') {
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

      // Mock 模式本地筛选，真实接口模式使用服务端结果
      const items = config.localDemo
        ? this.filterRows(all)
        : all;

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

  // Mock 模式本地筛选
  filterRows(rows) {
    const q = this.data.keyword.trim().toLowerCase();
    const scene = this.data.scene;
    const timeWindow = this.data.timeWindow;
    const distanceRange = this.data.distanceRange;

    const maxDistance = distanceRange === 'ALL'
      ? null
      : Number(distanceRange) / 1000;

    const now = new Date();

    const today = new Date(
      now.getFullYear(),
      now.getMonth(),
      now.getDate()
    );

    const tomorrow = new Date(today);
    tomorrow.setDate(today.getDate() + 1);

    const dayAfterTomorrow = new Date(tomorrow);
    dayAfterTomorrow.setDate(tomorrow.getDate() + 1);

    // 本周一
    const weekStart = new Date(today);
    weekStart.setDate(
      today.getDate() - (today.getDay() + 6) % 7
    );

    const weekEnd = new Date(weekStart);
    weekEnd.setDate(weekStart.getDate() + 7);

    // 周末
    const weekendStart = new Date(weekStart);
    weekendStart.setDate(weekStart.getDate() + 5);

    const weekendEnd = new Date(weekendStart);
    weekendEnd.setDate(weekendStart.getDate() + 2);

    // 如果本周末已经过去，筛选下周末
    if (today >= weekendEnd) {
      weekendStart.setDate(weekendStart.getDate() + 7);
      weekendEnd.setDate(weekendEnd.getDate() + 7);
    }

    return rows.filter(item => {
      // 活动类型
      const matchScene =
        scene === '全部' ||
        String(item.scene || '').includes(scene);

      // 关键词
      const content = [
        item.title,
        item.description,
        item.scene,
        item.location,
        ...(item.tags || [])
      ].join(' ').toLowerCase();

      const matchKeyword =
        !q || content.includes(q);

      // 活动时间
      const activityDate = getActivityDate(item.time);

      let matchTime = true;

      if (timeWindow !== 'ALL') {
        if (!activityDate) {
          matchTime = false;
        } else {
          switch (timeWindow) {
            case 'TODAY':
              matchTime =
                activityDate >= today &&
                activityDate < tomorrow;
              break;

            case 'TOMORROW':
              matchTime =
                activityDate >= tomorrow &&
                activityDate < dayAfterTomorrow;
              break;

            case 'THIS_WEEK':
              matchTime =
                activityDate >= today &&
                activityDate < weekEnd;
              break;

            case 'WEEKEND':
              matchTime =
                activityDate >= (today > weekendStart ? today : weekendStart) &&
                activityDate < weekendEnd;
              break;
          }
        }
      }

      // 活动距离，Mock 数据中的 distance 单位为 km
      const hasDistance =
        item.distance !== null &&
        item.distance !== undefined &&
        item.distance !== '';

      const itemDistance = Number(item.distance);

      const matchDistance =
        maxDistance === null ||
        (
          hasDistance &&
          Number.isFinite(itemDistance) &&
          itemDistance <= maxDistance
        );

      return (
        matchScene &&
        matchKeyword &&
        matchTime &&
        matchDistance
      );
    });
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

    // Mock 模式使用示例距离，不申请真实定位
    if (config.localDemo) {
      this.setData({
        distanceRange: value,
        error: ''
      }, () => {
        this.load(true);
      });
      return;
    }

    // 真实接口模式需要用户当前位置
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
